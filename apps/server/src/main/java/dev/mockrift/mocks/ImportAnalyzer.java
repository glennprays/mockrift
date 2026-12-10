package dev.mockrift.mocks;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.mockrift.sandboxes.importing.DocumentParser;
import dev.mockrift.sandboxes.importing.ImportException;
import dev.mockrift.sandboxes.importing.OpenApiImporter;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Reads an OpenAPI 3 or Postman v2.1 document and proposes resources and endpoints in the v2 item shapes. Nothing is
 * saved: the person switches rows on or off and applies the rest as one revision. Resources come from path pairs such
 * as /things and /things/{id}; unsupported parts are listed with the reason instead of being dropped silently.
 */
@Component
public class ImportAnalyzer {

  public record Row(String key, String kind, String label, String detail, JsonNode item, String resourceKey, boolean exists) {}

  public record Unsupported(String what, String reason) {}

  public record Analysis(String format, String title, int operations, List<Row> rows, List<Unsupported> unsupported) {}

  private static final ObjectMapper MAPPER = new ObjectMapper();
  private static final JsonNodeFactory F = JsonNodeFactory.instance;
  private static final int MAX_OPERATIONS = 200;
  private static final Pattern ID_LIKE = Pattern.compile("^(\\d+|[0-9a-fA-F]{8}-[0-9a-fA-F-]{27}|[a-z]{1,6}_[A-Za-z0-9]{6,})$");

  public Analysis analyze(String text, CompiledMock target) {
    JsonNode doc = DocumentParser.parse(text);
    List<Unsupported> unsupported = new ArrayList<>();
    List<Op> ops;
    String format;
    String title;
    if (doc.path("openapi").isTextual() && doc.get("openapi").asText().startsWith("3.")) {
      format = "OpenAPI 3";
      title = doc.path("info").path("title").asText("Imported API");
      ops = fromOpenApi(doc, unsupported);
    } else if (doc.has("swagger")) {
      throw new ImportException("IMPORT_UNSUPPORTED", "Swagger 2.0 is not supported. Convert it to OpenAPI 3 first.");
    } else if (doc.path("info").path("schema").asText("").contains("collection") || (doc.has("item") && doc.has("info"))) {
      format = "Postman collection v2.1";
      title = doc.path("info").path("name").asText("Imported collection");
      ops = fromPostman(doc, unsupported);
    } else {
      throw new ImportException("IMPORT_UNSUPPORTED", "This is not an OpenAPI 3 document or a Postman collection v2.1.");
    }
    if (ops.size() > MAX_OPERATIONS) {
      throw new ImportException("IMPORT_UNSUPPORTED", "More than " + MAX_OPERATIONS + " operations. Split the document.");
    }
    return build(format, title, ops, unsupported, target);
  }

  // ---- parsing -------------------------------------------------------------------------------------------------

  record Op(String method, String path, String name, List<Resp> responses, JsonNode requestBody) {}

  record Resp(int status, JsonNode body, String name) {}

  private List<Op> fromOpenApi(JsonNode doc, List<Unsupported> unsupported) {
    List<Op> ops = new ArrayList<>();
    var paths = doc.path("paths").fields();
    while (paths.hasNext()) {
      var pe = paths.next();
      for (String m : List.of("get", "post", "put", "patch", "delete")) {
        JsonNode op = pe.getValue().path(m);
        if (!op.isObject()) {
          continue;
        }
        String where = m.toUpperCase(Locale.ROOT) + " " + pe.getKey();
        for (String bad : List.of("callbacks", "security")) {
          if (op.has(bad)) {
            unsupported.add(new Unsupported(where, bad + " is not supported and was ignored"));
          }
        }
        JsonNode rb = op.path("requestBody").path("content");
        if (rb.isObject() && (rb.has("multipart/form-data") || rb.has("application/x-www-form-urlencoded")) && !rb.has("application/json")) {
          unsupported.add(new Unsupported(where, "uses multipart or form upload; the endpoint is created without a request body"));
        }
        List<Resp> responses = new ArrayList<>();
        var codes = op.path("responses").fields();
        while (codes.hasNext()) {
          var ce = codes.next();
          int status = "default".equals(ce.getKey()) ? 200 : parse(ce.getKey());
          JsonNode resp = ref(doc, ce.getValue());
          JsonNode media = resp.path("content").path("application/json");
          JsonNode body = null;
          if (media.isObject()) {
            List<String> warnings = new ArrayList<>();
            body = media.has("example") ? media.get("example") : firstExample(media);
            if (body == null && media.has("schema")) {
              body = OpenApiImporter.generate(doc, media.get("schema"), 0, new LinkedHashSet<>(), where, warnings);
            }
            warnings.forEach(w -> unsupported.add(new Unsupported(where, w)));
          }
          responses.add(new Resp(status, body, resp.path("description").asText("")));
        }
        ops.add(new Op(m.toUpperCase(Locale.ROOT), pe.getKey(), op.path("summary").asText(op.path("operationId").asText("")), responses, null));
      }
      for (String skipped : List.of("head", "options", "trace")) {
        if (pe.getValue().has(skipped)) {
          unsupported.add(new Unsupported(skipped.toUpperCase(Locale.ROOT) + " " + pe.getKey(), "method is not supported"));
        }
      }
    }
    if (doc.has("servers")) {
      unsupported.add(new Unsupported("servers", "ignored; the mock serves under its own URL"));
    }
    return ops;
  }

  private static JsonNode firstExample(JsonNode media) {
    JsonNode ex = media.path("examples");
    if (ex.isObject() && ex.size() > 0) {
      JsonNode first = ex.elements().next();
      return first.has("value") ? first.get("value") : null;
    }
    return null;
  }

  private static JsonNode ref(JsonNode doc, JsonNode node) {
    JsonNode cur = node;
    for (int i = 0; i < 8 && cur.has("$ref") && cur.get("$ref").asText().startsWith("#/"); i++) {
      cur = doc.at(cur.get("$ref").asText().substring(1));
    }
    return cur;
  }

  private static int parse(String code) {
    try {
      int s = Integer.parseInt(code);
      return s >= 100 && s <= 599 ? s : 200;
    } catch (NumberFormatException e) {
      return 200;
    }
  }

  private List<Op> fromPostman(JsonNode doc, List<Unsupported> unsupported) {
    List<Op> ops = new ArrayList<>();
    collect(doc.path("item"), ops, unsupported, "");
    return ops;
  }

  private void collect(JsonNode items, List<Op> ops, List<Unsupported> unsupported, String folder) {
    for (JsonNode it : items) {
      if (it.has("item")) {
        collect(it.get("item"), ops, unsupported, folder + it.path("name").asText() + " / ");
        continue;
      }
      JsonNode req = it.path("request");
      String method = req.path("method").asText("GET").toUpperCase(Locale.ROOT);
      String path = postmanPath(req.path("url"));
      String where = method + " " + path;
      if (!List.of("GET", "POST", "PUT", "PATCH", "DELETE").contains(method)) {
        unsupported.add(new Unsupported(where, "method is not supported"));
        continue;
      }
      if (req.path("body").path("mode").asText("").equals("formdata")) {
        unsupported.add(new Unsupported(where, "uses multipart upload; the endpoint is created without a request body"));
      }
      List<Resp> responses = new ArrayList<>();
      for (JsonNode r : it.path("response")) {
        JsonNode body = null;
        String raw = r.path("body").asText("");
        if (!raw.isEmpty()) {
          try {
            body = MAPPER.readTree(raw);
          } catch (java.io.IOException e) {
            body = F.textNode(raw);
          }
        }
        responses.add(new Resp(r.path("code").asInt(200), body, r.path("name").asText("")));
      }
      JsonNode requestBody = null;
      String rawBody = req.path("body").path("raw").asText("");
      if (!rawBody.isEmpty()) {
        try {
          requestBody = MAPPER.readTree(rawBody);
        } catch (java.io.IOException e) {
          requestBody = F.textNode(rawBody);
        }
      }
      ops.add(new Op(method, path, it.path("name").asText(), responses, requestBody));
    }
  }

  private static String postmanPath(JsonNode url) {
    List<String> segs = new ArrayList<>();
    if (url.path("path").isArray()) {
      url.get("path").forEach(p -> segs.add(p.isTextual() ? p.asText() : p.path("value").asText()));
    } else if (url.isTextual()) {
      String raw = url.asText().replaceFirst("^[a-z]+://[^/]*", "").replaceFirst("^\\{\\{[^}]+}}", "");
      for (String p : raw.split("\\?")[0].split("/")) {
        if (!p.isEmpty()) {
          segs.add(p);
        }
      }
    } else {
      String raw = url.path("raw").asText("").replaceFirst("^[a-z]+://[^/]*", "").replaceFirst("^\\{\\{[^}]+}}", "");
      for (String p : raw.split("\\?")[0].split("/")) {
        if (!p.isEmpty()) {
          segs.add(p);
        }
      }
    }
    StringBuilder sb = new StringBuilder();
    for (String s : segs) {
      String seg = s.startsWith(":") ? "{" + s.substring(1) + "}" : s.replaceAll("^\\{\\{(.+)}}$", "{$1}");
      sb.append('/').append(seg);
    }
    return sb.length() == 0 ? "/" : sb.toString();
  }

  // ---- proposing -----------------------------------------------------------------------------------------------

  private Analysis build(String format, String title, List<Op> ops, List<Unsupported> unsupported, CompiledMock target) {
    // resources from path pairs: /things with /things/{id}
    Map<String, String> resourceOf = new LinkedHashMap<>();
    Set<String> collections = new LinkedHashSet<>();
    for (Op op : ops) {
      String[] segs = CompiledMock.segments(op.path());
      if (segs.length == 1 && !segs[0].startsWith("{")) {
        collections.add(segs[0]);
      }
    }
    for (Op op : ops) {
      String[] segs = CompiledMock.segments(op.path());
      if (segs.length == 2 && segs[1].startsWith("{") && collections.contains(segs[0])) {
        resourceOf.put(segs[0], segs[0]);
      }
    }
    List<Row> rows = new ArrayList<>();
    for (String name : resourceOf.keySet()) {
      ObjectNode res = F.objectNode();
      res.put("name", name);
      res.putArray("states");
      res.putNull("initialState");
      res.putArray("stateChanges");
      ArrayNode initial = res.putArray("initialRecords");
      for (Op op : ops) {
        if (op.method().equals("GET") && op.path().equals("/" + name + "/{id}")) {
          Resp ok = pickOk(op);
          if (ok != null && ok.body() != null && ok.body().isObject()) {
            ObjectNode rec = ((ObjectNode) ok.body()).deepCopy();
            if (!rec.has("id")) {
              rec.put("id", "example_1");
            }
            initial.add(rec);
          }
        }
      }
      rows.add(new Row("resource:" + name, "resource", name, "resource, " + initial.size() + " example record" + (initial.size() == 1 ? "" : "s"), res, null,
          target != null && target.resources().values().stream().anyMatch(r -> r.path("name").asText().equalsIgnoreCase(name))));
    }
    for (Op op : ops) {
      String[] segs = CompiledMock.segments(op.path());
      String resName = segs.length >= 1 && resourceOf.containsKey(segs[0]) && (segs.length == 1 || (segs.length == 2 && segs[1].startsWith("{"))) ? segs[0] : null;
      ObjectNode ep = endpoint(op, resName);
      String key = "endpoint:" + op.method() + " " + op.path();
      boolean exists = target != null && target.endpoints().stream().anyMatch(e -> CompiledMock.shapeKey(e.method(), e.path()).equals(CompiledMock.shapeKey(op.method(), op.path())));
      rows.add(new Row(key, "endpoint", op.method() + " " + op.path(), op.responses().size() + " response" + (op.responses().size() == 1 ? "" : "s"), ep,
          resName == null ? null : "resource:" + resName, exists));
    }
    return new Analysis(format, title, ops.size(), rows, unsupported);
  }

  private static Resp pickOk(Op op) {
    for (Resp r : op.responses()) {
      if (r.status() >= 200 && r.status() < 300) {
        return r;
      }
    }
    return op.responses().isEmpty() ? null : op.responses().get(0);
  }

  private ObjectNode endpoint(Op op, String resource) {
    ObjectNode ep = F.objectNode();
    ep.put("name", op.name() == null ? "" : op.name());
    ep.put("method", op.method());
    ep.put("path", op.path());
    ObjectNode data = ep.putObject("data");
    String[] segs = CompiledMock.segments(op.path());
    String action = "none";
    if (resource != null) {
      boolean item = segs.length == 2;
      action = switch (op.method()) {
        case "POST" -> item ? "none" : "create";
        case "GET" -> "read";
        case "PUT", "PATCH" -> item ? "update" : "none";
        case "DELETE" -> item ? "delete" : "none";
        default -> "none";
      };
    }
    data.put("action", action);
    data.put("resourceRef", "none".equals(action) ? null : resource);
    data.putObject("mapping");
    data.put("callbackFrom", "none");
    ArrayNode responses = ep.putArray("responses");
    boolean defaultSet = false;
    List<Resp> source = op.responses().isEmpty() ? List.of(new Resp(200, null, "")) : op.responses();
    // the first 2xx response is the default; the others are kept as responses that need a rule the person writes
    Resp def = pickOk(new Op(op.method(), op.path(), op.name(), source, null));
    for (Resp r : source) {
      ObjectNode o = responses.addObject();
      o.put("name", r.name() == null ? "" : r.name());
      o.put("status", r.status());
      o.put("delayMs", 0);
      ObjectNode h = o.putObject("headers");
      if (r.body() != null && !r.body().isTextual()) {
        h.put("Content-Type", "application/json");
      }
      if (r.body() == null) {
        o.putNull("body");
      } else {
        o.set("body", r.body());
      }
      if (r == def && !defaultSet) {
        o.putNull("rule");
        defaultSet = true;
      } else {
        // a placeholder rule: switch it on with the X-Mock-Response header so Send can reach it
        ObjectNode rule = o.putObject("rule");
        rule.put("source", "header");
        rule.put("name", "X-Mock-Response");
        rule.put("op", "equals");
        rule.put("value", String.valueOf(r.status()));
      }
    }
    ObjectNode idem = ep.putObject("idempotency");
    idem.put("mode", "off");
    idem.put("header", "Idempotency-Key");
    idem.put("ttlSeconds", 86400);
    idem.put("conflictStatus", 409);
    if (op.requestBody() != null) {
      ObjectNode first = (ObjectNode) responses.get(0);
      ObjectNode ex = first.putObject("exampleRequest");
      ex.putObject("headers");
      ex.set("body", op.requestBody());
    }
    return ep;
  }

  /** Turns a path like /orders/ord_12345 into /orders/{id} when the segment looks like an id. */
  public static String templatePath(String path) {
    StringBuilder sb = new StringBuilder();
    for (String s : CompiledMock.segments(path)) {
      sb.append('/').append(ID_LIKE.matcher(s).matches() ? "{id}" : s);
    }
    return sb.length() == 0 ? "/" : sb.toString();
  }
}
