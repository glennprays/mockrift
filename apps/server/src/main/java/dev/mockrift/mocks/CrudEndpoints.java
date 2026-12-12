package dev.mockrift.mocks;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The five CRUD endpoints a resource offers on creation, with the ones that already exist marked. */
public final class CrudEndpoints {

  private CrudEndpoints() {}

  public static List<Map<String, Object>> build(String resourceId, String resourceName, List<JsonNode> existing) {
    String base = "/" + resourceName.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
    String single = singular(resourceName);
    Object[][] defs = {
        {"create", "POST", base, "Create " + single, 201},
        {"list", "GET", base, "List " + resourceName, 200},
        {"read", "GET", base + "/{id}", "Get " + single, 200},
        {"update", "PATCH", base + "/{id}", "Update " + single, 200},
        {"delete", "DELETE", base + "/{id}", "Delete " + single, 200},
    };
    List<Map<String, Object>> out = new ArrayList<>();
    for (Object[] d : defs) {
      String method = (String) d[1];
      String path = (String) d[2];
      boolean exists = existing.stream().anyMatch(e -> method.equals(e.path("method").asText()) && CompiledMock.shapeKey(method, path).equals(
          CompiledMock.shapeKey(e.path("method").asText(), e.path("path").asText())));
      Map<String, Object> m = new LinkedHashMap<>();
      m.put("key", d[0]);
      m.put("exists", exists);
      m.put("item", endpoint(resourceId, (String) d[0], method, path, (String) d[3], (Integer) d[4]));
      out.add(m);
    }
    return out;
  }

  static Map<String, Object> endpoint(String resourceId, String key, String method, String path, String name, int status) {
    Map<String, Object> data = new LinkedHashMap<>();
    String action = switch (key) {
      case "create" -> "create";
      case "update" -> "update";
      case "delete" -> "delete";
      default -> "read";
    };
    data.put("action", action);
    data.put("resourceId", resourceId);
    data.put("mapping", Map.of());
    data.put("callbackFrom", "create".equals(key) ? "header" : "none");
    Object body = switch (key) {
      case "list" -> Map.of("data", "{{records}}");
      case "create", "read", "update", "delete" -> "{{record}}";
      default -> null;
    };
    Map<String, Object> response = new LinkedHashMap<>();
    response.put("name", "");
    response.put("status", status);
    response.put("delayMs", 0);
    response.put("headers", Map.of());
    response.put("body", body);
    response.put("rule", null);
    Map<String, Object> notFound = new LinkedHashMap<>();
    Map<String, Object> item = new LinkedHashMap<>();
    item.put("name", name);
    item.put("method", method);
    item.put("path", path);
    item.put("data", data);
    item.put("responses", List.of(response));
    item.put("idempotency", Map.of("mode", "create".equals(key) ? "optional" : "off", "header", "Idempotency-Key", "ttlSeconds", 86400, "conflictStatus", 409));
    return item;
  }

  static String singular(String name) {
    String n = name.trim();
    if (n.endsWith("ies") && n.length() > 3) {
      return n.substring(0, n.length() - 3) + "y";
    }
    if (n.endsWith("s") && !n.endsWith("ss") && n.length() > 1) {
      return n.substring(0, n.length() - 1);
    }
    return n;
  }
}
