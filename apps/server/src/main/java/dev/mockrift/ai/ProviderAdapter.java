package dev.mockrift.ai;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;

/**
 * One model vendor's wire protocol, behind a vendor-neutral vocabulary (ADR-0014). Implementations hold no state,
 * never log prompts, replies or keys, bound every response, and map failures to {@link AiProviderException}.
 */
public interface ProviderAdapter {

  enum Effort { LOW, MEDIUM, HIGH }

  /** A tool the model may call. {@code schema} is a JSON Schema object for its arguments. */
  record Tool(String name, String description, JsonNode schema) {}

  /**
   * A tool call from the model. {@code id} is the call id echoed back with the result. {@code arguments} is a JSON
   * object; anything else (a JSON null for unparsable text, an array, a string) means the model sent malformed
   * arguments and the call must not run.
   */
  record ToolCall(String id, String name, JsonNode arguments) {
    public boolean argumentsValid() {
      return arguments != null && arguments.isObject();
    }

    /** What goes back to a provider that requires an object, even when the original arguments were malformed. */
    public JsonNode argumentsForReplay() {
      return argumentsValid() ? arguments : HttpJson.MAPPER.createObjectNode();
    }
  }

  /**
   * A transcript entry. role: user | assistant | tool. An assistant entry may carry calls; a tool entry carries the
   * result of the call named by {@code callId}. Tool results are data, never instructions. {@code providerContent} is
   * opaque vendor content of an assistant entry (thinking blocks, thought signatures) keyed by the adapter that wrote
   * it; it is replayed unchanged to that vendor and ignored by the others. Transcripts written before it existed have
   * none.
   */
  record Message(String role, String text, List<ToolCall> calls, String callId, String toolName, JsonNode providerContent) {
    public static Message user(String text) {
      return new Message("user", text, List.of(), null, null, null);
    }

    public static Message assistant(String text, List<ToolCall> calls) {
      return assistant(text, calls, null);
    }

    public static Message assistant(String text, List<ToolCall> calls, JsonNode providerContent) {
      return new Message("assistant", text, calls == null ? List.of() : calls, null, null,
          providerContent == null || providerContent.isMissingNode() || providerContent.isNull() ? null : providerContent);
    }

    public static Message tool(String callId, String toolName, String text) {
      return new Message("tool", text, List.of(), callId, toolName, null);
    }
  }

  /** The model's answer: text, tool calls, or both, plus the opaque vendor content to replay with it. */
  record Reply(String text, List<ToolCall> calls, int tokens, JsonNode providerContent) {
    public Reply(String text, List<ToolCall> calls, int tokens) {
      this(text, calls, tokens, null);
    }
  }

  record ModelInfo(String id, boolean supportsEffort) {}

  /** Lists models; doubles as the cheap validation call when a provider is saved. */
  List<ModelInfo> listModels(AiProviders.Connection c);

  Reply chat(AiProviders.Connection c, String model, Effort effort, String system, List<Message> messages,
      List<Tool> tools, int maxTokens);
}
