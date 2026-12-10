package dev.mockrift.mocks;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Builds a Postman collection (v2.1) or an OpenAPI 3 document from a mock's saved definition. Only what a person wrote
 * is exported: paths, methods, response examples and rule hints; no ids, secrets, access keys or stored data. Template
 * values in bodies are exported as written ({{record.id}}), since they are what the mock evaluates.
 */
@Component
public class MockExport {

  private static final JsonNodeFactory F = JsonNodeFactory.instance;

  /** A Postman collection whose requests point at {{baseUrl}}, which is the mock's URL. */
  public ObjectNode postman(JsonNode mock, String baseUrl) {
    ObjectNode root = F.objectNode();
    ObjectNode info = root.putObject("info");
    info.put("name", mock.path("mock").path("name").asText("Mockrift mock"));
    info.put("schema", "https://schema.getpostman.com/json/collection/v2.1.0/collection.json");
    ArrayNode variables = root.putArray("variable");
    variables.addObject().put("key", "baseUrl").put("value", baseUrl);
    ArrayNode items = root.putArray("item");
    for (JsonNode e : mock.path("endpoints")) {
      ObjectNode item = items.addObject();
      String name = e.path("name").asText("");
      item.put("name", name.isBlank() ? e.path("method").asText() + " " + e.path("path").asText() : name);
      ObjectNode request = item.putObject("request");
      request.put("method", e.path("method").asText("GET"));
      ArrayNode headers = request.putArray("header");
      ObjectNode url = request.putObject("url");
      String path = e.path("path").asText("/");
      url.put("raw", "{{baseUrl}}" + path.replaceAll("\\{([A-Za-z0-9_]+)}", ":$1"));
      ArrayNode host = url.putArray("host");
      host.add("{{baseUrl}}");
      ArrayNode segments = url.putArray("path");
      for (String s : CompiledMock.segments(path)) {
        segments.add(s.startsWith("{") ? ":" + s.substring(1, s.length() - 1) : s);
      }
      JsonNode first = e.path("responses").isArray() && !e.path("responses").isEmpty() ? e.path("responses").get(0) : null;
      JsonNode example = first == null ? null : first.path("exampleRequest");
      if (example != null && example.path("headers").isObject()) {
        example.path("headers").fields().forEachRemaining(h -> headers.addObject().put("key", h.getKey()).put("value", h.getValue().asText()));
      }
      if (example != null && !example.path("body").isMissingNode() && !example.path("body").isNull()) {
        ObjectNode body = request.putObject("body");
        body.put("mode", "raw");
        body.put("raw", example.get("body").isTextual() ? example.get("body").asText() : example.get("body").toString());
        body.putObject("options").putObject("raw").put("language", "json");
      }
      ArrayNode responses = item.putArray("response");
      for (JsonNode r : e.path("responses")) {
        ObjectNode out = responses.addObject();
        out.put("name", r.path("name").asText("").isBlank() ? "Status " + r.path("status").asInt() : r.path("name").asText());
        out.put("code", r.path("status").asInt(200));
        out.put("status", "");
        ArrayNode h = out.putArray("header");
        r.path("headers").fields().forEachRemaining(x -> h.addObject().put("key", x.getKey()).put("value", x.getValue().asText()));
        JsonNode body = r.path("body");
        out.put("body", body.isMissingNode() || body.isNull() ? "" : body.isTextual() ? body.asText() : body.toString());
        out.set("originalRequest", request.deepCopy());
      }
    }
    return root;
  }

  /** An OpenAPI 3.0 document: one operation per endpoint, one response per status with its first example body. */
  public ObjectNode openApi(JsonNode mock, String baseUrl) {
    ObjectNode root = F.objectNode();
    root.put("openapi", "3.0.3");
    ObjectNode info = root.putObject("info");
    info.put("title", mock.path("mock").path("name").asText("Mockrift mock"));
    info.put("version", String.valueOf(mock.path("currentRevision").asInt(1)));
    root.putArray("servers").addObject().put("url", baseUrl);
    ObjectNode paths = root.putObject("paths");
    Map<String, ObjectNode> byPath = new LinkedHashMap<>();
    for (JsonNode e : mock.path("endpoints")) {
      String path = e.path("path").asText("/");
      ObjectNode item = byPath.computeIfAbsent(path, p -> paths.putObject(p));
      ObjectNode op = item.putObject(e.path("method").asText("GET").toLowerCase(Locale.ROOT));
      String name = e.path("name").asText("");
      if (!name.isBlank()) {
        op.put("summary", name);
      }
      ArrayNode params = op.putArray("parameters");
      for (String s : CompiledMock.segments(path)) {
        if (s.startsWith("{")) {
          ObjectNode p = params.addObject();
          p.put("name", s.substring(1, s.length() - 1));
          p.put("in", "path");
          p.put("required", true);
          p.putObject("schema").put("type", "string");
        }
      }
      if (params.isEmpty()) {
        op.remove("parameters");
      }
      JsonNode first = e.path("responses").isArray() && !e.path("responses").isEmpty() ? e.path("responses").get(0) : null;
      JsonNode requestBody = first == null ? null : first.path("exampleRequest").path("body");
      if (requestBody != null && !requestBody.isMissingNode() && !requestBody.isNull()) {
        op.putObject("requestBody").putObject("content").putObject("application/json").set("example", requestBody);
      }
      ObjectNode responses = op.putObject("responses");
      for (JsonNode r : e.path("responses")) {
        String code = String.valueOf(r.path("status").asInt(200));
        ObjectNode resp = responses.has(code) ? (ObjectNode) responses.get(code) : responses.putObject(code);
        if (!resp.has("description")) {
          String n = r.path("name").asText("");
          resp.put("description", n.isBlank() ? "Status " + code : n);
        }
        JsonNode body = r.path("body");
        if (!body.isMissingNode() && !body.isNull() && !resp.has("content")) {
          String type = r.path("headers").path("Content-Type").asText(body.isTextual() ? "text/plain" : "application/json");
          resp.putObject("content").putObject(type).set("example", body);
        }
      }
    }
    return root;
  }
}
