package dev.mockrift.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** OpenAI and OpenAI-compatible chat completions (also the protocol most self-hosted gateways speak). */
final class OpenAiAdapter implements ProviderAdapter {

  private static final String OPENAI_BASE = "https://api.openai.com/v1";
  private static final int MAX_MODELS = 1000;

  private final Duration timeout;
  private final Duration modelsTimeout;

  OpenAiAdapter(Duration timeout, Duration modelsTimeout) {
    this.timeout = timeout;
    this.modelsTimeout = modelsTimeout;
  }

  private static String base(AiProviders.Connection c) {
    return c.baseUrl() == null ? OPENAI_BASE : c.baseUrl();
  }

  private static Map<String, String> auth(AiProviders.Connection c) {
    return Map.of("Authorization", "Bearer " + c.apiKey());
  }

  @Override
  public List<ModelInfo> listModels(AiProviders.Connection c) {
    JsonNode data = HttpJson.get(base(c) + "/models", auth(c), modelsTimeout).path("data");
    if (!data.isArray()) {
      throw new AiProviderException("AI_PROVIDER_ERROR", "the provider's model list has no data array");
    }
    List<ModelInfo> out = new ArrayList<>();
    for (JsonNode item : data) {
      if (item.path("id").isTextual() && out.size() < MAX_MODELS) {
        String id = item.path("id").asText();
        out.add(new ModelInfo(id, reasoning(id)));
      }
    }
    out.sort((a, b) -> a.id().compareTo(b.id()));
    return out;
  }

  /** Only OpenAI's reasoning families take reasoning_effort; a compatible gateway may reject it, so it is off there. */
  private static boolean reasoning(String id) {
    return id.startsWith("o1") || id.startsWith("o3") || id.startsWith("o4") || id.startsWith("gpt-5");
  }

  @Override
  public Reply chat(AiProviders.Connection c, String model, Effort effort, String system, List<Message> messages,
      List<Tool> tools, int maxTokens) {
    ObjectNode body = HttpJson.MAPPER.createObjectNode();
    body.put("model", model);
    body.put("stream", false);
    ArrayNode msgs = body.putArray("messages");
    msgs.addObject().put("role", "system").put("content", system);
    for (Message m : messages) {
      ObjectNode n = msgs.addObject();
      switch (m.role()) {
        case "tool" -> n.put("role", "tool").put("tool_call_id", m.callId()).put("content", m.text());
        case "assistant" -> {
          n.put("role", "assistant").put("content", m.text());
          if (!m.calls().isEmpty()) {
            ArrayNode calls = n.putArray("tool_calls");
            for (ToolCall call : m.calls()) {
              ObjectNode f = calls.addObject().put("id", call.id()).put("type", "function").putObject("function");
              f.put("name", call.name()).put("arguments", call.argumentsForReplay().toString());
            }
          }
        }
        default -> n.put("role", "user").put("content", m.text());
      }
    }
    if (!tools.isEmpty()) {
      ArrayNode defs = body.putArray("tools");
      for (Tool t : tools) {
        ObjectNode f = defs.addObject().put("type", "function").putObject("function");
        f.put("name", t.name()).put("description", t.description()).set("parameters", t.schema());
      }
    }
    if (c.type().equals("openai")) {
      body.put("max_completion_tokens", maxTokens);
      if (effort != null && reasoning(model)) {
        body.put("reasoning_effort", effort.name().toLowerCase());
      }
    } else {
      body.put("max_tokens", maxTokens);
    }
    JsonNode out = HttpJson.post(base(c) + "/chat/completions", auth(c), body, timeout);
    return parseReply(out);
  }

  /** A completion with no usable choice, or a choice with neither text nor tool calls, is a provider error. */
  static Reply parseReply(JsonNode out) {
    JsonNode choices = out.path("choices");
    if (!choices.isArray() || choices.isEmpty()) {
      throw HttpJson.unusable(out.has("error")
          ? "The provider answered with an error instead of a reply."
          : "The provider's answer had no reply in it.");
    }
    JsonNode message = choices.path(0).path("message");
    if (!message.isObject()) {
      throw HttpJson.unusable("The provider's answer had no reply in it.");
    }
    List<ToolCall> calls = new ArrayList<>();
    for (JsonNode call : message.path("tool_calls")) {
      JsonNode fn = call.path("function");
      calls.add(new ToolCall(call.path("id").asText(""), fn.path("name").asText(""), parseArguments(fn.path("arguments"))));
    }
    String text = text(message.path("content"));
    if (text.isBlank() && calls.isEmpty()) {
      throw HttpJson.unusable("The model returned an empty answer. Try again or choose another model.");
    }
    return new Reply(text, calls, out.path("usage").path("total_tokens").asInt(0));
  }

  /** Content is a string, or (some gateways) an array of text parts. */
  private static String text(JsonNode content) {
    if (content.isTextual()) {
      return content.asText();
    }
    StringBuilder sb = new StringBuilder();
    for (JsonNode part : content) {
      if (part.path("text").isTextual()) {
        sb.append(part.path("text").asText());
      }
    }
    return sb.toString();
  }

  /**
   * Arguments arrive as a JSON-encoded object, or (some gateways) as the object itself. No arguments at all is an
   * empty object. Anything else (unparsable text, an array, a number) comes back as a non-object node so the call is
   * refused as malformed rather than run with defaults.
   */
  static JsonNode parseArguments(JsonNode raw) {
    if (raw.isObject()) {
      return raw;
    }
    if (raw.isMissingNode() || raw.isNull() || (raw.isTextual() && raw.asText().isBlank())) {
      return HttpJson.MAPPER.createObjectNode();
    }
    if (!raw.isTextual()) {
      return raw;
    }
    try {
      JsonNode n = HttpJson.MAPPER.readTree(raw.asText());
      return n == null || n.isMissingNode() ? NullNode.getInstance() : n;
    } catch (java.io.IOException e) {
      return NullNode.getInstance();
    }
  }
}
