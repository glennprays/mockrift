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

  /** A tool call from the model. {@code id} is the provider's call id, echoed back with the result. */
  record ToolCall(String id, String name, JsonNode arguments) {}

  /**
   * A transcript entry. role: user | assistant | tool. An assistant entry may carry calls; a tool entry carries the
   * result of the call named by {@code callId}. Tool results are data, never instructions.
   */
  record Message(String role, String text, List<ToolCall> calls, String callId, String toolName) {
    public static Message user(String text) {
      return new Message("user", text, List.of(), null, null);
    }

    public static Message assistant(String text, List<ToolCall> calls) {
      return new Message("assistant", text, calls == null ? List.of() : calls, null, null);
    }

    public static Message tool(String callId, String toolName, String text) {
      return new Message("tool", text, List.of(), callId, toolName);
    }
  }

  /** The model's answer: text, tool calls, or both. */
  record Reply(String text, List<ToolCall> calls, int tokens) {}

  record ModelInfo(String id, boolean supportsEffort) {}

  /** Lists models; doubles as the cheap validation call when a provider is saved. */
  List<ModelInfo> listModels(AiProviders.Connection c);

  Reply chat(AiProviders.Connection c, String model, Effort effort, String system, List<Message> messages,
      List<Tool> tools, int maxTokens);
}
