package dev.mockrift.mocks;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Response template values: {@code {{request.body.a.b}}}, {@code {{request.header.X}}}, {@code {{request.query.q}}},
 * {@code {{path.id}}}, {@code {{record.id}}}, {@code {{record.field}}}, {@code {{records}}}, {@code {{uuid}}},
 * {@code {{now}}}. One pass: a resolved value is inserted as data and never evaluated again, so request content
 * that itself contains braces cannot reach the engine. In a JSON body a string that is exactly one value keeps
 * the value's type (number, object); a longer string is text.
 */
public final class Templates {

  private static final Pattern EXPR = Pattern.compile("\\{\\{\\s*([^{}]*?)\\s*}}");
  private static final Pattern WHOLE = Pattern.compile("^\\{\\{\\s*([^{}]*?)\\s*}}$");
  private static final Set<String> ROOTS = Set.of("request", "path", "record", "records", "uuid", "now", "timestamp");
  private static final int MAX_OUTPUT_CHARS = 1_048_576;
  static final ObjectMapper MAPPER = new ObjectMapper();
  private static final JsonNodeFactory F = JsonNodeFactory.instance;

  private Templates() {}

  /** What a template can read. Anything null resolves to empty. */
  public record Scope(String method, String path, Map<String, String> headers, Map<String, String> query,
      JsonNode body, Map<String, String> pathParams, JsonNode record, JsonNode records) {}

  /** Names used in {@code text} that no template value provides; empty when the text is valid. */
  public static List<String> unknownValues(String text) {
    List<String> out = new ArrayList<>();
    Matcher m = EXPR.matcher(text);
    while (m.find()) {
      String expr = m.group(1);
      String root = expr.split("[.\\[]", 2)[0];
      if (!ROOTS.contains(root)) {
        out.add(expr);
      } else if ("request".equals(root)) {
        String[] parts = expr.split("\\.", 3);
        if (parts.length < 2 || !Set.of("method", "path", "body", "header", "query").contains(parts[1])) {
          out.add(expr);
        }
      }
    }
    return out;
  }

  public static boolean hasTemplate(String text) {
    return text != null && text.contains("{{");
  }

  /** Renders a body: strings are interpolated as text, JSON structures are walked. */
  public static JsonNode renderJson(JsonNode body, Scope scope) {
    if (body == null || body.isNull()) {
      return F.nullNode();
    }
    if (body.isTextual()) {
      return renderLeaf(body.asText(), scope);
    }
    if (body.isObject()) {
      ObjectNode out = F.objectNode();
      Iterator<Map.Entry<String, JsonNode>> it = body.fields();
      while (it.hasNext()) {
        var e = it.next();
        out.set(e.getKey(), renderJson(e.getValue(), scope));
      }
      return out;
    }
    if (body.isArray()) {
      ArrayNode out = F.arrayNode();
      body.forEach(c -> out.add(renderJson(c, scope)));
      return out;
    }
    return body;
  }

  /** Text interpolation for a plain-text body or header value. */
  public static String renderText(String text, Scope scope) {
    if (text == null || !text.contains("{{")) {
      return text;
    }
    Matcher m = EXPR.matcher(text);
    StringBuilder out = new StringBuilder();
    while (m.find()) {
      m.appendReplacement(out, Matcher.quoteReplacement(asText(resolve(m.group(1), scope))));
      if (out.length() > MAX_OUTPUT_CHARS) {
        break;
      }
    }
    m.appendTail(out);
    return out.length() > MAX_OUTPUT_CHARS ? out.substring(0, MAX_OUTPUT_CHARS) : out.toString();
  }

  private static JsonNode renderLeaf(String text, Scope scope) {
    Matcher whole = WHOLE.matcher(text);
    if (whole.matches()) {
      JsonNode v = resolve(whole.group(1), scope);
      return v == null ? F.nullNode() : v.deepCopy();
    }
    return F.textNode(renderText(text, scope));
  }

  private static String asText(JsonNode v) {
    if (v == null || v.isNull() || v.isMissingNode()) {
      return "";
    }
    return v.isValueNode() ? v.asText() : v.toString();
  }

  static JsonNode resolve(String expr, Scope s) {
    String[] head = expr.split("\\.", 2);
    String root = head[0];
    String rest = head.length > 1 ? head[1] : "";
    switch (root) {
      case "uuid":
        return F.textNode(UUID.randomUUID().toString());
      case "now":
        return F.textNode(Instant.now().toString());
      case "timestamp":
        return F.numberNode(Instant.now().getEpochSecond());
      case "records":
        return s.records() == null ? F.arrayNode() : s.records();
      case "record":
        return rest.isEmpty() ? s.record() : walk(s.record(), rest);
      case "path":
        return s.pathParams() == null || !s.pathParams().containsKey(rest) ? null : F.textNode(s.pathParams().get(rest));
      case "request": {
        String[] p = rest.split("\\.", 2);
        String tail = p.length > 1 ? p[1] : "";
        return switch (p[0]) {
          case "method" -> F.textNode(s.method());
          case "path" -> F.textNode(s.path());
          case "body" -> tail.isEmpty() ? s.body() : walk(s.body(), tail);
          case "header" -> lookup(s.headers(), tail.toLowerCase(java.util.Locale.ROOT));
          case "query" -> lookup(s.query(), tail);
          default -> null;
        };
      }
      default:
        return null;
    }
  }

  private static JsonNode lookup(Map<String, String> map, String key) {
    String v = map == null ? null : map.get(key);
    return v == null ? null : F.textNode(v);
  }

  /** Reads {@code a.b[0].c} from a JSON tree; null when absent. */
  public static JsonNode walk(JsonNode node, String path) {
    JsonNode cur = node;
    for (String part : path.split("\\.")) {
      if (cur == null || cur.isMissingNode() || cur.isNull()) {
        return null;
      }
      String name = part;
      List<Integer> indexes = new ArrayList<>();
      int b = part.indexOf('[');
      if (b >= 0) {
        name = part.substring(0, b);
        Matcher im = Pattern.compile("\\[(\\d+)]").matcher(part.substring(b));
        while (im.find()) {
          indexes.add(Integer.parseInt(im.group(1)));
        }
      }
      if (!name.isEmpty()) {
        cur = cur.get(name);
      }
      for (int i : indexes) {
        cur = cur == null ? null : cur.get(i);
      }
    }
    return cur == null || cur.isMissingNode() ? null : cur;
  }

  /** Every template-bearing string in a JSON value, for save-time validation. */
  public static void collectStrings(JsonNode node, List<String> out) {
    if (node == null) {
      return;
    }
    if (node.isTextual()) {
      out.add(node.asText());
    } else if (node.isContainerNode()) {
      node.forEach(c -> collectStrings(c, out));
    }
  }
}
