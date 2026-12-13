package dev.mockrift.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Anthropic Messages API. Effort becomes an extended-thinking budget on models that support it. The assistant's
 * content blocks (thinking with its signature, text, tool_use) are kept as opaque provider content and replayed in the
 * same order, since a tool-use turn with thinking must send its thinking blocks back unchanged.
 */
final class AnthropicAdapter implements ProviderAdapter {

  static final String KEY = "anthropic";
  private static final String BASE = "https://api.anthropic.com/v1";
  private static final String VERSION = "2023-06-01";

  private final Duration timeout;
  private final Duration modelsTimeout;
  private final String base;

  AnthropicAdapter(Duration timeout, Duration modelsTimeout) {
    this(timeout, modelsTimeout, BASE);
  }

  /** {@code base} is the API root; only tests point it elsewhere. */
  AnthropicAdapter(Duration timeout, Duration modelsTimeout, String base) {
    this.timeout = timeout;
    this.modelsTimeout = modelsTimeout;
    this.base = base;
  }

  private static Map<String, String> auth(AiProviders.Connection c) {
    return Map.of("x-api-key", c.apiKey(), "anthropic-version", VERSION);
  }

  @Override
  public List<ModelInfo> listModels(AiProviders.Connection c) {
    JsonNode data = HttpJson.get(base + "/models?limit=100", auth(c), modelsTimeout).path("data");
    if (!data.isArray()) {
      throw HttpJson.unusable("The provider's model list was not in the expected form.");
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
    return parseReply(HttpJson.post(base + "/messages", auth(c), request(model, effort, system, messages, tools, maxTokens), timeout));
  }

  static ObjectNode request(String model, Effort effort, String system, List<Message> messages, List<Tool> tools, int maxTokens) {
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
    ArrayNode results = null; // the open user message collecting consecutive tool results
    for (Message m : messages) {
      if (!"tool".equals(m.role())) {
        results = null;
      }
      switch (m.role()) {
        case "assistant" -> msgs.addObject().put("role", "assistant").set("content", assistantContent(m));
        case "tool" -> {
          if (results == null) {
            results = msgs.addObject().put("role", "user").putArray("content");
          }
          results.addObject().put("type", "tool_result").put("tool_use_id", m.callId()).put("content", m.text());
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
    return body;
  }

  /**
   * The stored blocks in their order, with each tool_use taking the id, name and input of the matching call (ids may
   * have been made unique by the agent). Without stored blocks (older transcripts) the content is rebuilt from text
   * and calls.
   */
  private static ArrayNode assistantContent(Message m) {
    ArrayNode content = HttpJson.MAPPER.createArrayNode();
    JsonNode stored = m.providerContent() == null ? null : m.providerContent().path(KEY);
    if (stored != null && stored.isArray()) {
      int i = 0;
      for (JsonNode block : stored) {
        if ("tool_use".equals(block.path("type").asText())) {
          if (i < m.calls().size()) {
            ToolCall call = m.calls().get(i++);
            content.addObject().put("type", "tool_use").put("id", call.id()).put("name", call.name()).set("input", call.argumentsForReplay());
          }
        } else {
          content.add(block.deepCopy());
        }
      }
      for (; i < m.calls().size(); i++) {
        ToolCall call = m.calls().get(i);
        content.addObject().put("type", "tool_use").put("id", call.id()).put("name", call.name()).set("input", call.argumentsForReplay());
      }
      return content;
    }
    if (!m.text().isBlank()) {
      content.addObject().put("type", "text").put("text", m.text());
    }
    for (ToolCall call : m.calls()) {
      content.addObject().put("type", "tool_use").put("id", call.id()).put("name", call.name()).set("input", call.argumentsForReplay());
    }
    return content;
  }

  static Reply parseReply(JsonNode out) {
    JsonNode blocks = out.path("content");
    if (!blocks.isArray()) {
      throw HttpJson.unusable(out.has("error")
          ? "The provider answered with an error instead of a reply."
          : "The provider's answer had no reply in it.");
    }
    StringBuilder text = new StringBuilder();
    List<ToolCall> calls = new ArrayList<>();
    for (JsonNode part : blocks) {
      switch (part.path("type").asText()) {
        case "text" -> text.append(part.path("text").asText(""));
        case "tool_use" -> calls.add(new ToolCall(part.path("id").asText(""), part.path("name").asText(""),
            part.has("input") ? part.get("input") : HttpJson.MAPPER.createObjectNode()));
        default -> { }
      }
    }
    if (text.toString().isBlank() && calls.isEmpty()) {
      throw HttpJson.unusable("The model returned an empty answer. Try again or choose another model.");
    }
    ObjectNode provider = HttpJson.MAPPER.createObjectNode();
    provider.set(KEY, blocks);
    return new Reply(text.toString(), calls,
        out.path("usage").path("input_tokens").asInt(0) + out.path("usage").path("output_tokens").asInt(0), provider);
  }
}
