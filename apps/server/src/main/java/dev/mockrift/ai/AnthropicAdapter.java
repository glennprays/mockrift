package dev.mockrift.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Anthropic Messages API. Effort becomes an extended-thinking budget on models that support it. */
final class AnthropicAdapter implements ProviderAdapter {

  private static final String BASE = "https://api.anthropic.com/v1";
  private static final String VERSION = "2023-06-01";

  private final Duration timeout;
  private final Duration modelsTimeout;

  AnthropicAdapter(Duration timeout, Duration modelsTimeout) {
    this.timeout = timeout;
    this.modelsTimeout = modelsTimeout;
  }

  private static Map<String, String> auth(AiProviders.Connection c) {
    return Map.of("x-api-key", c.apiKey(), "anthropic-version", VERSION);
  }

  @Override
  public List<ModelInfo> listModels(AiProviders.Connection c) {
    JsonNode data = HttpJson.get(BASE + "/models?limit=100", auth(c), modelsTimeout).path("data");
    if (!data.isArray()) {
      throw new AiProviderException("AI_PROVIDER_ERROR", "the provider's model list has no data array");
    }
    List<ModelInfo> out = new ArrayList<>();
    for (JsonNode item : data) {
      if (item.path("id").isTextual()) {
        String id = item.path("id").asText();
        out.add(new ModelInfo(id, thinking(id)));
      }
    }
    return out;
  }

  private static boolean thinking(String id) {
    return id.contains("sonnet-4") || id.contains("opus-4") || id.contains("3-7") || id.contains("-5");
  }

  @Override
  public Reply chat(AiProviders.Connection c, String model, Effort effort, String system, List<Message> messages,
      List<Tool> tools, int maxTokens) {
    ObjectNode body = HttpJson.MAPPER.createObjectNode();
    body.put("model", model);
    body.put("system", system);
    int budget = effort == null || !thinking(model) ? 0 : switch (effort) {
      case LOW -> 1024;
      case MEDIUM -> 4096;
      case HIGH -> 12000;
    };
    body.put("max_tokens", Math.max(maxTokens, budget + 1024));
    if (budget > 0) {
      body.putObject("thinking").put("type", "enabled").put("budget_tokens", budget);
    }
    ArrayNode msgs = body.putArray("messages");
    for (Message m : messages) {
      switch (m.role()) {
        case "assistant" -> {
          ArrayNode content = msgs.addObject().put("role", "assistant").putArray("content");
          if (!m.text().isBlank()) {
            content.addObject().put("type", "text").put("text", m.text());
          }
          for (ToolCall call : m.calls()) {
            content.addObject().put("type", "tool_use").put("id", call.id()).put("name", call.name())
                .set("input", call.arguments());
          }
        }
        case "tool" -> {
          ObjectNode r = msgs.addObject().put("role", "user").putArray("content").addObject();
          r.put("type", "tool_result").put("tool_use_id", m.callId()).put("content", m.text());
        }
        default -> msgs.addObject().put("role", "user").put("content", m.text());
      }
    }
    if (!tools.isEmpty()) {
      ArrayNode defs = body.putArray("tools");
      for (Tool t : tools) {
        ObjectNode d = defs.addObject();
        d.put("name", t.name()).put("description", t.description()).set("input_schema", t.schema());
      }
    }
    JsonNode out = HttpJson.post(BASE + "/messages", auth(c), body, timeout);
    StringBuilder text = new StringBuilder();
    List<ToolCall> calls = new ArrayList<>();
    for (JsonNode part : out.path("content")) {
      switch (part.path("type").asText()) {
        case "text" -> text.append(part.path("text").asText());
        case "tool_use" -> calls.add(new ToolCall(part.path("id").asText(), part.path("name").asText(), part.path("input")));
        default -> { }
      }
    }
    return new Reply(text.toString(), calls,
        out.path("usage").path("input_tokens").asInt(0) + out.path("usage").path("output_tokens").asInt(0));
  }
}
