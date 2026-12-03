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
import java.util.concurrent.Semaphore;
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

  private final AiSettingsService settings;
  private final AiProviderClient client;
  private final DefinitionValidator validator;
  private final Semaphore slots;
  private final int maxPromptChars;
  private final String systemPrompt;

  public DraftProposalService(AiSettingsService settings, AiProviderClient client, DefinitionValidator validator,
      @Value("${mockrift.ai.max-concurrent:2}") int maxConcurrent,
      @Value("${mockrift.ai.max-prompt-chars:8000}") int maxPromptChars) {
    this.settings = settings;
    this.client = client;
    this.validator = validator;
    this.slots = new Semaphore(maxConcurrent);
    this.maxPromptChars = maxPromptChars;
    this.systemPrompt = load("/ai/draft-system-prompt.md").replace("{{SCHEMA}}", load("/schema/scenario-schema.json"));
  }

  public Proposal generate(String prompt) {
    if (prompt == null || prompt.isBlank() || prompt.length() > maxPromptChars) {
      throw ApiException.badRequest("AI_PROMPT_INVALID", "prompt must be 1 to " + maxPromptChars + " characters");
    }
    AiSettingsService.Connection c = settings.requireConnection(true);
    return run(c, systemPrompt, "<request>\n" + prompt + "\n</request>", "<request>\n" + prompt + "\n</request>");
  }

  /** One attempt plus at most one repair; provider failures propagate without a repair. */
  private Proposal run(AiSettingsService.Connection c, String system, String firstUser, String repairBase) {
    if (!slots.tryAcquire()) {
      throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "AI_BUSY", "another AI request is running; try again");
    }
    try {
      String reply = client.chat(c, system, firstUser);
      Attempt attempt = evaluate(reply);
      if (attempt.failure == null && attempt.errors.isEmpty()) {
        return attempt.toProposal(c.model(), 1);
      }
      String previous = reply.length() > PREVIOUS_REPLY_CHARS ? reply.substring(0, PREVIOUS_REPLY_CHARS) : reply;
      String repair = repairBase + "\nYour previous reply was rejected.\n<previous>\n" + previous
          + "\n</previous>\n<errors>\n" + attempt.errorText() + "\n</errors>\nReturn the corrected JSON object only.";
      attempt = evaluate(client.chat(c, system, repair));
      if (attempt.failure != null) {
        throw new AiProviderException("AI_OUTPUT_INVALID",
            "the model did not return a usable definition after 2 attempts");
      }
      return attempt.toProposal(c.model(), 2);
    } finally {
      slots.release();
    }
  }

  private Attempt evaluate(String reply) {
    try {
      Map<String, Object> def = AiOutputParser.parse(reply);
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
