package dev.mockrift.ai;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.mockrift.shared.api.ApiException;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Free-form single-turn chat (questions, troubleshooting, small talk). Stateless: no parsing, no persistence,
 * no state mutation. Producing definitions stays in {@link DraftProposalService}.
 */
@Service
public class AiChatService {

  public record ChatReply(String answer, String model) {}

  private static final int MAX_ANSWER_CHARS = 64_000;
  private static final int MAX_DEFINITION_CHARS = 200_000;
  private static final ObjectMapper MAPPER = new ObjectMapper();
  private static final String TRUNCATED = "\n[truncated]";

  private final AiSettingsService settings;
  private final AiProviderClient client;
  private final int maxPromptChars;
  private final String systemPrompt;

  public AiChatService(AiSettingsService settings, AiProviderClient client,
      @Value("${mockrift.ai.max-prompt-chars:8000}") int maxPromptChars) {
    this.settings = settings;
    this.client = client;
    this.maxPromptChars = maxPromptChars;
    this.systemPrompt = load("/ai/chat-system-prompt.md");
  }

  /** The user message: optional current definition, then the question; shared with the live eval runner. */
  public static String userMessage(String prompt, String definitionJson) {
    String definition = definitionJson == null ? "" : "<definition>\n" + definitionJson + "\n</definition>\n";
    return definition + "<request>\n" + prompt + "\n</request>";
  }

  public ChatReply ask(String prompt, Map<String, Object> definition) {
    if (prompt == null || prompt.isBlank() || prompt.length() > maxPromptChars) {
      throw ApiException.badRequest("AI_PROMPT_INVALID", "prompt must be 1 to " + maxPromptChars + " characters");
    }
    String json = null;
    if (definition != null) {
      try {
        json = MAPPER.writeValueAsString(definition);
      } catch (JsonProcessingException e) {
        throw ApiException.badRequest("BAD_REQUEST", "definition cannot be serialized");
      }
      if (json.length() > MAX_DEFINITION_CHARS) {
        throw ApiException.badRequest("AI_INPUT_TOO_LARGE", "definition exceeds " + MAX_DEFINITION_CHARS + " characters");
      }
    }
    AiSettingsService.Connection c = settings.requireConnection(true);
    String reply = client.chat(c, systemPrompt, userMessage(prompt, json));
    String answer = reply == null ? "" : reply.trim();
    if (answer.isEmpty()) {
      throw new AiProviderException("AI_OUTPUT_INVALID", "the model returned an empty reply");
    }
    if (answer.length() > MAX_ANSWER_CHARS) {
      answer = answer.substring(0, MAX_ANSWER_CHARS) + TRUNCATED;
    }
    return new ChatReply(answer, c.model());
  }

  private static String load(String resource) {
    try (var in = AiChatService.class.getResourceAsStream(resource)) {
      if (in == null) {
        throw new IllegalStateException("missing classpath resource " + resource);
      }
      return new String(in.readAllBytes(), StandardCharsets.UTF_8).stripTrailing();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
