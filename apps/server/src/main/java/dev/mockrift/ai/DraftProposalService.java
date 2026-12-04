package dev.mockrift.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.mockrift.sandboxes.service.DefinitionValidator;
import dev.mockrift.shared.api.ApiException;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.concurrent.Semaphore;
import java.util.function.UnaryOperator;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * Prompt -> validated proposal (ADR-0010). Stateless and not transactional: no DB transaction
 * may span the provider call. Nothing is persisted; applying a proposal is a normal draft save.
 */
@Service
public class DraftProposalService {

  public record Proposal(Map<String, Object> definition, List<String> assumptions, List<String> warnings,
      List<DefinitionValidator.ValidationError> errors, boolean valid, String model, int attempts) {}

  private static final int PREVIOUS_REPLY_CHARS = 32_000;
  private static final int MAX_ERROR_LINES = 30;
  private static final int MAX_ENRICH_CHARS = 200_000;

  private final AiSettingsService settings;
  private final AiProviderClient client;
  private final DefinitionValidator validator;
  private final Semaphore slots;
  private final int maxPromptChars;
  private final String systemPrompt;
  private final String enrichSystemPrompt;
  private final ObjectMapper mapper = new ObjectMapper();

  public DraftProposalService(AiSettingsService settings, AiProviderClient client, DefinitionValidator validator,
      @Value("${mockrift.ai.max-concurrent:2}") int maxConcurrent,
      @Value("${mockrift.ai.max-prompt-chars:8000}") int maxPromptChars) {
    this.settings = settings;
    this.client = client;
    this.validator = validator;
    this.slots = new Semaphore(maxConcurrent);
    this.maxPromptChars = maxPromptChars;
    this.systemPrompt = load("/ai/draft-system-prompt.md").replace("{{SCHEMA}}", load("/schema/scenario-schema.json"));
    this.enrichSystemPrompt = systemPrompt + "\n" + load("/ai/enrich-rules.md");
  }

  public Proposal generate(String prompt) {
    if (prompt == null || prompt.isBlank() || prompt.length() > maxPromptChars) {
      throw ApiException.badRequest("AI_PROMPT_INVALID", "prompt must be 1 to " + maxPromptChars + " characters");
    }
    AiSettingsService.Connection c = settings.requireConnection(true);
    String user = "<request>\n" + prompt + "\n</request>";
    return run(c, systemPrompt, user, user, UnaryOperator.identity());
  }

  /** Proposes improvements to an existing definition; every existing METHOD path is kept. */
  public Proposal enrich(Map<String, Object> definition, String instructions) {
    if (definition == null || !(definition.get("endpoints") instanceof List<?>)) {
      throw ApiException.badRequest("BAD_REQUEST", "definition with an endpoints list is required");
    }
    String guidance = instructions == null ? "" : instructions;
    if (guidance.length() > maxPromptChars) {
      throw ApiException.badRequest("AI_PROMPT_INVALID", "instructions must be at most " + maxPromptChars + " characters");
    }
    String json;
    try {
      json = mapper.writeValueAsString(definition);
    } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
      throw ApiException.badRequest("BAD_REQUEST", "definition cannot be serialized");
    }
    if (json.length() > MAX_ENRICH_CHARS) {
      throw ApiException.badRequest("AI_INPUT_TOO_LARGE", "definition exceeds " + MAX_ENRICH_CHARS + " characters");
    }
    AiSettingsService.Connection c = settings.requireConnection(true);
    String user = "<definition>\n" + json + "\n</definition>\n<request>\n" + guidance + "\n</request>";
    return run(c, enrichSystemPrompt, user, user, parsed -> restoreDropped(definition, parsed));
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> restoreDropped(Map<String, Object> input, Map<String, Object> output) {
    List<Object> outEndpoints = output.get("endpoints") instanceof List<?> l ? new ArrayList<>(l) : new ArrayList<>();
    java.util.Set<String> present = new java.util.HashSet<>();
    for (Object o : outEndpoints) {
      if (o instanceof Map<?, ?> m) {
        present.add(endpointKey(m));
      }
    }
    List<String> restoredWarnings = new ArrayList<>();
    for (Object o : (List<?>) input.get("endpoints")) {
      if (o instanceof Map<?, ?> m && !present.contains(endpointKey(m))) {
        Map<String, Object> copy = new LinkedHashMap<>((Map<String, Object>) m);
        copy.remove("id");
        outEndpoints.add(copy);
        restoredWarnings.add("AI removed " + endpointKey(m) + "; restored from the draft");
      }
    }
    if (restoredWarnings.isEmpty()) {
      return output;
    }
    Map<String, Object> result = new LinkedHashMap<>(output);
    result.put("endpoints", outEndpoints);
    List<Object> warnings = result.get("warnings") instanceof List<?> w ? new ArrayList<>(w) : new ArrayList<>();
    warnings.addAll(restoredWarnings);
    result.put("warnings", warnings);
    return result;
  }

  private static String endpointKey(Map<?, ?> endpoint) {
    return endpoint.get("method") + " " + DefinitionValidator.normalizePath(String.valueOf(endpoint.get("path")));
  }

  /** One attempt plus at most one repair; provider failures propagate without a repair. */
  private Proposal run(AiSettingsService.Connection c, String system, String firstUser, String repairBase,
      UnaryOperator<Map<String, Object>> afterParse) {
    if (!slots.tryAcquire()) {
      throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "AI_BUSY", "another AI request is running; try again");
    }
    try {
      String reply = client.chat(c, system, firstUser);
      Attempt attempt = evaluate(reply, afterParse);
      if (attempt.failure == null && attempt.errors.isEmpty()) {
        return attempt.toProposal(c.model(), 1);
      }
      String previous = reply.length() > PREVIOUS_REPLY_CHARS ? reply.substring(0, PREVIOUS_REPLY_CHARS) : reply;
      String repair = repairBase + "\nYour previous reply was rejected.\n<previous>\n" + previous
          + "\n</previous>\n<errors>\n" + attempt.errorText() + "\n</errors>\nReturn the corrected JSON object only.";
      attempt = evaluate(client.chat(c, system, repair), afterParse);
      if (attempt.failure != null) {
        throw new AiProviderException("AI_OUTPUT_INVALID",
            "the model did not return a usable definition after 2 attempts");
      }
      return attempt.toProposal(c.model(), 2);
    } finally {
      slots.release();
    }
  }

  private Attempt evaluate(String reply, UnaryOperator<Map<String, Object>> afterParse) {
    try {
      Map<String, Object> def = afterParse.apply(AiOutputParser.parse(reply));
      return new Attempt(def, validator.validate(def).errors(), null);
    } catch (AiOutputParser.OutputInvalid e) {
      return new Attempt(null, List.of(), e.getMessage());
    }
  }

  private record Attempt(Map<String, Object> definition, List<DefinitionValidator.ValidationError> errors,
      String failure) {

    String errorText() {
      if (failure != null) {
        return failure;
      }
      List<String> lines = new ArrayList<>();
      for (DefinitionValidator.ValidationError e : errors) {
        if (lines.size() == MAX_ERROR_LINES) {
          break;
        }
        lines.add(e.pointer() + " " + e.code() + " " + e.message());
      }
      return String.join("\n", lines);
    }

    Proposal toProposal(String model, int attempts) {
      return new Proposal(definition, strings(definition.get("assumptions")), strings(definition.get("warnings")),
          errors, errors.isEmpty(), model, attempts);
    }

    private static List<String> strings(Object value) {
      List<String> out = new ArrayList<>();
      if (value instanceof List<?> list) {
        for (Object o : list) {
          if (o instanceof String s) {
            out.add(s);
          }
        }
      }
      return out;
    }
  }

  private static String load(String resource) {
    try (var in = DraftProposalService.class.getResourceAsStream(resource)) {
      if (in == null) {
        throw new IllegalStateException("missing classpath resource " + resource);
      }
      return new String(in.readAllBytes(), StandardCharsets.UTF_8).stripTrailing();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
