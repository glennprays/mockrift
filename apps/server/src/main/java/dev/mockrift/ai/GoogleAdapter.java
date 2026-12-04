package dev.mockrift.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Google Gemini generateContent. The key travels in a header, never in the URL, so it cannot land in a log. */
final class GoogleAdapter implements ProviderAdapter {

  private static final String BASE = "https://generativelanguage.googleapis.com/v1beta";

  private final Duration timeout;
  private final Duration modelsTimeout;

  GoogleAdapter(Duration timeout, Duration modelsTimeout) {
    this.timeout = timeout;
    this.modelsTimeout = modelsTimeout;
  }

  private static Map<String, String> auth(AiProviders.Connection c) {
    return Map.of("x-goog-api-key", c.apiKey());
  }

  @Override
  public List<ModelInfo> listModels(AiProviders.Connection c) {
    JsonNode data = HttpJson.get(BASE + "/models?pageSize=200", auth(c), modelsTimeout).path("models");
    if (!data.isArray()) {
      throw new AiProviderException("AI_PROVIDER_ERROR", "the provider's model list has no models array");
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
    ObjectNode body = HttpJson.MAPPER.createObjectNode();
    body.putObject("systemInstruction").putArray("parts").addObject().put("text", system);
    ArrayNode contents = body.putArray("contents");
    for (Message m : messages) {
      switch (m.role()) {
        case "assistant" -> {
          ArrayNode parts = contents.addObject().put("role", "model").putArray("parts");
          if (!m.text().isBlank()) {
            parts.addObject().put("text", m.text());
          }
          for (ToolCall call : m.calls()) {
            ObjectNode f = parts.addObject().putObject("functionCall");
            f.put("name", call.name()).set("args", call.arguments());
          }
        }
        case "tool" -> {
          ObjectNode f = contents.addObject().put("role", "user").putArray("parts").addObject().putObject("functionResponse");
          f.put("name", m.toolName()).putObject("response").put("result", m.text());
        }
        default -> contents.addObject().put("role", "user").putArray("parts").addObject().put("text", m.text());
      }
    }
    if (!tools.isEmpty()) {
      ArrayNode decls = body.putArray("tools").addObject().putArray("functionDeclarations");
      for (Tool t : tools) {
        ObjectNode d = decls.addObject();
        d.put("name", t.name()).put("description", t.description()).set("parameters", t.schema());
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
    JsonNode out = HttpJson.post(BASE + "/models/" + model + ":generateContent", auth(c), body, timeout);
    StringBuilder text = new StringBuilder();
    List<ToolCall> calls = new ArrayList<>();
    int n = 0;
    for (JsonNode part : out.path("candidates").path(0).path("content").path("parts")) {
      if (part.has("text")) {
        text.append(part.path("text").asText());
      } else if (part.has("functionCall")) {
        calls.add(new ToolCall("call_" + (n++), part.path("functionCall").path("name").asText(),
            part.path("functionCall").path("args")));
      }
    }
    return new Reply(text.toString(), calls, out.path("usageMetadata").path("totalTokenCount").asInt(0));
  }
}
