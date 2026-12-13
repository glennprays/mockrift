package dev.mockrift.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Google Gemini generateContent. The key travels in a header, never in the URL, so it cannot land in a log. The
 * model's parts (with any thought signatures) are kept as opaque provider content and replayed unchanged, since a
 * function-calling turn must send its thought signatures back.
 */
final class GoogleAdapter implements ProviderAdapter {

  static final String KEY = "google";
  private static final String BASE = "https://generativelanguage.googleapis.com/v1beta";

  private final Duration timeout;
  private final Duration modelsTimeout;
  private final String base;

  GoogleAdapter(Duration timeout, Duration modelsTimeout) {
    this(timeout, modelsTimeout, BASE);
  }

  /** {@code base} is the API root; only tests point it elsewhere. */
  GoogleAdapter(Duration timeout, Duration modelsTimeout, String base) {
    this.timeout = timeout;
    this.modelsTimeout = modelsTimeout;
    this.base = base;
  }

  private static Map<String, String> auth(AiProviders.Connection c) {
    return Map.of("x-goog-api-key", c.apiKey());
  }

  @Override
  public List<ModelInfo> listModels(AiProviders.Connection c) {
    JsonNode data = HttpJson.get(base + "/models?pageSize=200", auth(c), modelsTimeout).path("models");
    if (!data.isArray()) {
      throw HttpJson.unusable("The provider's model list was not in the expected form.");
    }
    List<ModelInfo> out = new ArrayList<>();
    for (JsonNode item : data) {
      boolean generates = false;
      for (JsonNode method : item.path("supportedGenerationMethods")) {
        generates |= "generateContent".equals(method.asText());
      }
      String name = item.path("name").asText("");
      if (generates && name.startsWith("models/")) {
        String id = name.substring("models/".length());
        out.add(new ModelInfo(id, id.contains("2.5") || id.contains("-3")));
      }
    }
    return out;
  }

  @Override
  public Reply chat(AiProviders.Connection c, String model, Effort effort, String system, List<Message> messages,
      List<Tool> tools, int maxTokens) {
    return parseReply(HttpJson.post(base + "/models/" + model + ":generateContent", auth(c),
        request(model, effort, system, messages, tools, maxTokens), timeout));
  }

  static ObjectNode request(String model, Effort effort, String system, List<Message> messages, List<Tool> tools, int maxTokens) {
    ObjectNode body = HttpJson.MAPPER.createObjectNode();
    body.putObject("systemInstruction").putArray("parts").addObject().put("text", system);
    ArrayNode contents = body.putArray("contents");
    ArrayNode results = null; // the open user content collecting consecutive function responses
    for (Message m : messages) {
      if (!"tool".equals(m.role())) {
        results = null;
      }
      switch (m.role()) {
        case "assistant" -> contents.addObject().put("role", "model").set("parts", modelParts(m));
        case "tool" -> {
          if (results == null) {
            results = contents.addObject().put("role", "user").putArray("parts");
          }
          ObjectNode f = results.addObject().putObject("functionResponse");
          f.put("name", m.toolName()).putObject("response").put("result", m.text());
        }
        default -> contents.addObject().put("role", "user").putArray("parts").addObject().put("text", m.text());
      }
    }
    if (!tools.isEmpty()) {
      ArrayNode decls = body.putArray("tools").addObject().putArray("functionDeclarations");
      for (Tool t : tools) {
        ObjectNode d = decls.addObject();
        d.put("name", t.name()).put("description", t.description()).set("parametersJsonSchema", t.schema());
      }
    }
    ObjectNode gen = body.putObject("generationConfig");
    gen.put("maxOutputTokens", maxTokens);
    if (effort != null && (model.contains("2.5") || model.contains("-3"))) {
      gen.putObject("thinkingConfig").put("thinkingBudget", switch (effort) {
        case LOW -> 512;
        case MEDIUM -> 2048;
        case HIGH -> 8192;
      });
    }
    return body;
  }

  /**
   * The stored parts in their order, each functionCall part keeping its other fields (thoughtSignature, id) with the
   * name and args of the matching call. Without stored parts (older transcripts) they are rebuilt from text and calls.
   */
  private static ArrayNode modelParts(Message m) {
    ArrayNode parts = HttpJson.MAPPER.createArrayNode();
    JsonNode stored = m.providerContent() == null ? null : m.providerContent().path(KEY);
    int i = 0;
    if (stored != null && stored.isArray()) {
      for (JsonNode part : stored) {
        if (part.has("functionCall")) {
          if (i < m.calls().size()) {
            ToolCall call = m.calls().get(i++);
            ObjectNode copy = (ObjectNode) part.deepCopy();
            ObjectNode fc = copy.putObject("functionCall");
            if (part.path("functionCall").path("id").isTextual()) {
              fc.put("id", part.path("functionCall").path("id").asText());
            }
            fc.put("name", call.name()).set("args", call.argumentsForReplay());
            parts.add(copy);
          }
        } else {
          parts.add(part.deepCopy());
        }
      }
    } else if (!m.text().isBlank()) {
      parts.addObject().put("text", m.text());
    }
    for (; i < m.calls().size(); i++) {
      ToolCall call = m.calls().get(i);
      parts.addObject().putObject("functionCall").put("name", call.name()).set("args", call.argumentsForReplay());
    }
    return parts;
  }

  static Reply parseReply(JsonNode out) {
    JsonNode candidates = out.path("candidates");
    if (!candidates.isArray() || candidates.isEmpty()) {
      throw HttpJson.unusable(out.path("promptFeedback").has("blockReason")
          ? "The provider blocked this request."
          : out.has("error") ? "The provider answered with an error instead of a reply." : "The provider's answer had no reply in it.");
    }
    JsonNode parts = candidates.path(0).path("content").path("parts");
    StringBuilder text = new StringBuilder();
    List<ToolCall> calls = new ArrayList<>();
    for (JsonNode part : parts) {
      if (part.has("functionCall")) {
        JsonNode fc = part.path("functionCall");
        String id = fc.path("id").asText("");
        calls.add(new ToolCall(id.isBlank() ? "call_" + UUID.randomUUID() : id, fc.path("name").asText(""),
            fc.has("args") ? fc.get("args") : HttpJson.MAPPER.createObjectNode()));
      } else if (part.path("text").isTextual() && !part.path("thought").asBoolean(false)) {
        text.append(part.path("text").asText());
      }
    }
    if (text.toString().isBlank() && calls.isEmpty()) {
      throw HttpJson.unusable("The model returned an empty answer. Try again or choose another model.");
    }
    ObjectNode provider = HttpJson.MAPPER.createObjectNode();
    provider.set(KEY, parts.isArray() ? parts : HttpJson.MAPPER.createArrayNode());
    return new Reply(text.toString(), calls, out.path("usageMetadata").path("totalTokenCount").asInt(0), provider);
  }
}
