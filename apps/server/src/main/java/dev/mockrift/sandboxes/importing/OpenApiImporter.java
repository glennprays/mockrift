package dev.mockrift.sandboxes.importing;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Deterministic OpenAPI 3.0/3.1 subset to Mockrift definition 0.3 conversion (no LLM). */
public final class OpenApiImporter {

  public record Converted(ObjectNode definition, List<String> warnings) {}

  static final int MAX_OPERATIONS = 200;
  static final int MAX_SAMPLE_DEPTH = 5;
  private static final List<String> METHODS = List.of("get", "post", "put", "patch", "delete");
  private static final List<String> SKIPPED = List.of("head", "options", "trace");
  private static final Pattern SEGMENT = Pattern.compile("^(\\{[A-Za-z0-9_]+\\}|[^{}]*)$");
  private static final JsonNodeFactory F = JsonNodeFactory.instance;
  private static final ObjectMapper MAPPER = new ObjectMapper();

  private OpenApiImporter() {}

  public static Converted convert(JsonNode doc) {
    List<String> warnings = new ArrayList<>();
    ObjectNode def = F.objectNode();
    def.put("schemaVersion", "0.3");
    def.put("name", doc.path("info").path("title").asText("Imported API"));
    ArrayNode endpoints = def.putArray("endpoints");

    if (doc.has("servers")) {
      warnings.add("servers: not supported, ignored (the mock serves under /s/{slug})");
    }
    if (doc.has("security")) {
      warnings.add("security: not supported, ignored");
    }
    JsonNode paths = doc.path("paths");
    Iterator<Map.Entry<String, JsonNode>> pit = paths.fields();
    while (pit.hasNext()) {
      var pe = pit.next();
      String path = pe.getKey();
      JsonNode item = pe.getValue();
      for (String skipped : SKIPPED) {
        if (item.has(skipped)) {
          warnings.add("paths." + path + "." + skipped + ": method not supported, skipped");
        }
      }
      for (String method : METHODS) {
        JsonNode op = item.get(method);
        if (op == null || !op.isObject()) {
          continue;
        }
        if (endpoints.size() >= MAX_OPERATIONS) {
          throw new ImportException("TOO_MANY_OPERATIONS", "more than " + MAX_OPERATIONS + " operations");
        }
        String where = "paths." + path + "." + method;
        endpoints.add(endpoint(doc, path, method, item, op, where, warnings));
      }
    }
    if (!warnings.isEmpty()) {
      ArrayNode w = def.putArray("warnings");
      warnings.forEach(w::add);
    }
    return new Converted(def, warnings);
  }

  private static ObjectNode endpoint(JsonNode doc, String path, String method, JsonNode item, JsonNode op,
      String where, List<String> warnings) {
    ObjectNode ep = F.objectNode();
    ep.put("method", method.toUpperCase(java.util.Locale.ROOT));
    ep.put("path", path);
    for (String seg : path.split("/")) {
      if (!seg.isEmpty() && !SEGMENT.matcher(seg).matches()) {
        warnings.add(where + ": path segment '" + seg + "' is not a valid Mockrift template; fix it in the editor");
      }
    }
    for (String unsupported : List.of("requestBody", "security", "callbacks")) {
      if (op.has(unsupported)) {
        warnings.add(where + "." + unsupported + ": not supported, ignored");
      }
    }
    if (op.has("parameters") || item.has("parameters")) {
      warnings.add(where + ".parameters: not supported, match conditions are not generated");
    }
    JsonNode responses = op.path("responses");
    String code = chooseCode(responses);
    ObjectNode response = ep.putObject("response");
    int status = 200;
    JsonNode resp = null;
    if (code != null) {
      resp = resolve(doc, responses.get(code), where + ".responses." + code, warnings, new LinkedHashSet<>());
      status = "default".equals(code) ? 200 : parseStatus(code);
    }
    response.put("status", status);
    if (resp != null) {
      if (resp.has("links")) {
        warnings.add(where + ".responses." + code + ".links: not supported, ignored");
      }
      JsonNode media = resp.path("content").path("application/json");
      if (media.isObject()) {
        JsonNode sample = sampleFor(doc, media, where + ".responses." + code, warnings);
        if (sample != null && sample.isObject()) {
          response.set("bodyJson", sample);
        } else if (sample != null && !sample.isNull()) {
          response.put("body", sample.toString());
        }
      }
    }
    return ep;
  }

  private static int parseStatus(String code) {
    try {
      int s = Integer.parseInt(code);
      return s >= 100 && s <= 599 ? s : 200;
    } catch (NumberFormatException e) {
      return 200; // "2XX" style ranges
    }
  }

  private static String chooseCode(JsonNode responses) {
    if (!responses.isObject() || responses.isEmpty()) {
      return null;
    }
    String best = null;
    Iterator<String> it = responses.fieldNames();
    String first = null;
    while (it.hasNext()) {
      String c = it.next();
      if (first == null) {
        first = c;
      }
      if (c.length() == 3 && c.charAt(0) == '2' && Character.isDigit(c.charAt(1)) && Character.isDigit(c.charAt(2))
          && (best == null || c.compareTo(best) < 0)) {
        best = c;
      }
    }
    return best != null ? best : first;
  }

  private static JsonNode sampleFor(JsonNode doc, JsonNode media, String where, List<String> warnings) {
    if (media.has("example")) {
      return media.get("example");
    }
    JsonNode examples = media.path("examples");
    if (examples.isObject() && !examples.isEmpty()) {
      JsonNode ex = examples.elements().next();
      if (ex.has("value")) {
        return ex.get("value");
      }
    }
    if (media.has("schema")) {
      return generate(doc, media.get("schema"), 0, new LinkedHashSet<>(), where + ".content.application/json.schema",
          warnings);
    }
    return null;
  }

  /** Resolves a local $ref; null (with a warning) for external refs and cycles. */
  private static JsonNode resolve(JsonNode doc, JsonNode node, String where, List<String> warnings,
      Set<String> path) {
    if (node == null) {
      return null;
    }
    if (!node.has("$ref")) {
      return node;
    }
    String ref = node.get("$ref").asText();
    if (!ref.startsWith("#/")) {
      warnings.add(where + ": external $ref '" + ref + "' is not supported");
      return null;
    }
    if (!path.add(ref)) {
      warnings.add(where + ": cyclic $ref '" + ref + "' stopped");
      return null;
    }
    JsonNode target = doc.at(ref.substring(1));
    if (target.isMissingNode()) {
      warnings.add(where + ": $ref '" + ref + "' not found");
      return null;
    }
    return resolve(doc, target, where, warnings, path);
  }

  public static JsonNode generate(JsonNode doc, JsonNode schema, int depth, Set<String> refPath, String where,
      List<String> warnings) {
    if (schema == null || !schema.isObject()) {
      return F.nullNode();
    }
    if (schema.has("$ref")) {
      String ref = schema.get("$ref").asText();
      if (!ref.startsWith("#/")) {
        warnings.add(where + ": external $ref '" + ref + "' is not supported");
        return F.nullNode();
      }
      if (refPath.contains(ref)) {
        warnings.add(where + ": cyclic $ref '" + ref + "' stopped");
        return F.nullNode();
      }
      JsonNode target = doc.at(ref.substring(1));
      if (target.isMissingNode()) {
        warnings.add(where + ": $ref '" + ref + "' not found");
        return F.nullNode();
      }
      Set<String> next = new LinkedHashSet<>(refPath);
      next.add(ref);
      return generate(doc, target, depth, next, where, warnings);
    }
    if (schema.has("example")) {
      return schema.get("example");
    }
    for (String combo : List.of("allOf", "oneOf", "anyOf")) {
      if (schema.has(combo) && schema.get(combo).isArray() && !schema.get(combo).isEmpty()) {
        warnings.add(where + "." + combo + ": not fully supported, the first branch is used");
        return generate(doc, schema.get(combo).get(0), depth, refPath, where, warnings);
      }
    }
    if (schema.has("enum") && schema.get("enum").isArray() && !schema.get("enum").isEmpty()) {
      return schema.get("enum").get(0);
    }
    String type = schema.path("type").isTextual() ? schema.get("type").asText() : schema.has("properties") ? "object" : "";
    switch (type) {
      case "object" -> {
        ObjectNode o = F.objectNode();
        if (depth >= MAX_SAMPLE_DEPTH) {
          return o;
        }
        Iterator<Map.Entry<String, JsonNode>> it = schema.path("properties").fields();
        while (it.hasNext()) {
          var e = it.next();
          o.set(e.getKey(), generate(doc, e.getValue(), depth + 1, refPath, where, warnings));
        }
        return o;
      }
      case "array" -> {
        ArrayNode a = F.arrayNode();
        if (depth < MAX_SAMPLE_DEPTH) {
          a.add(generate(doc, schema.get("items"), depth + 1, refPath, where, warnings));
        }
        return a;
      }
      case "integer", "number" -> {
        return F.numberNode(0);
      }
      case "boolean" -> {
        return F.booleanNode(false);
      }
      case "string" -> {
        return switch (schema.path("format").asText()) {
          case "date-time" -> F.textNode("2026-01-01T00:00:00Z");
          case "uuid" -> F.textNode("00000000-0000-0000-0000-000000000000");
          default -> F.textNode("string");
        };
      }
      default -> {
        return F.nullNode();
      }
    }
  }
}
