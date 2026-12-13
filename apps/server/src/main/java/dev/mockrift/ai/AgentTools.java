package dev.mockrift.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.mockrift.shared.api.ApiException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * The tools the agent may call and the per-tool policy (ADR-0014, ADR-0016). Read tools and propose_items are always
 * allowed (they never write to a mock). Runtime tools ask by default; each may be set to allow, except that resetting
 * shared data always asks.
 */
@Component
public class AgentTools {

  public record Def(String name, String label, boolean act, boolean canAllow, String description, String schemaJson) {}

  public static final List<Def> ALL = List.of(
      new Def("read_mock", "Read the mock", false, false,
          "Read the saved definition of this mock: its resources, endpoints with their responses, and scenarios.",
          "{\"type\":\"object\",\"properties\":{}}"),
      new Def("read_resource_records", "Read stored data", false, false,
          "Read the records a resource holds in one session (default: shared).",
          "{\"type\":\"object\",\"required\":[\"resource\"],\"properties\":{\"resource\":{\"type\":\"string\"},"
              + "\"session\":{\"type\":\"string\"}}}"),
      new Def("read_traffic", "Read traffic", false, false,
          "Read recent calls, state changes and webhooks of this mock, newest first.",
          "{\"type\":\"object\",\"properties\":{\"kind\":{\"type\":\"string\",\"enum\":[\"all\",\"call\",\"state\",\"webhook\"]},"
              + "\"unmatched\":{\"type\":\"boolean\"},\"session\":{\"type\":\"string\"},\"limit\":{\"type\":\"integer\"}}}"),
      new Def("read_deliveries", "Read webhook deliveries", false, false,
          "Read recent webhook events of this mock with their delivery status.",
          "{\"type\":\"object\",\"properties\":{\"limit\":{\"type\":\"integer\"}}}"),
      new Def("explain_call", "Explain a call", false, false,
          "Say why a recorded call matched or did not match. Takes the key of a call row from read_traffic.",
          "{\"type\":\"object\",\"required\":[\"trafficId\"],\"properties\":{\"trafficId\":{\"type\":\"string\"}}}"),
      new Def("propose_items", "Propose changes", false, false,
          "Propose new or changed endpoints, resources or scenarios. Nothing is saved: they open as unsaved tabs the person can Send, edit and Save. "
              + "To change an existing item send its id. Each entry is {kind, id?, item}.",
          "{\"type\":\"object\",\"required\":[\"items\"],\"properties\":{\"items\":{\"type\":\"array\",\"items\":{\"type\":\"object\","
              + "\"required\":[\"kind\",\"item\"],\"properties\":{\"kind\":{\"type\":\"string\",\"enum\":[\"endpoint\",\"resource\",\"scenario\"]},"
              + "\"id\":{\"type\":\"string\"},\"item\":{\"type\":\"object\"}}}}}}"),
      new Def("set_scenario_for_everyone", "Turn a scenario on or off for everyone", true, true,
          "Turn a scenario of this mock on for everyone for some minutes (or until turned off), or off. scenario is its id, "
              + "its slug (the header value, e.g. server-error) or its exact name.",
          "{\"type\":\"object\",\"required\":[\"scenario\",\"on\"],\"properties\":{\"scenario\":{\"type\":\"string\"},"
              + "\"on\":{\"type\":\"boolean\"},\"minutes\":{\"type\":\"integer\"}}}"),
      new Def("reset_session", "Reset a session's data", true, true,
          "Remove the records, pending state changes and idempotency keys of one session. Resetting shared data always asks.",
          "{\"type\":\"object\",\"required\":[\"session\"],\"properties\":{\"session\":{\"type\":\"string\"}}}"),
      new Def("send_test_call", "Send a test call", true, true,
          "Send one call to this mock as a test, in the session preview-agent.",
          "{\"type\":\"object\",\"required\":[\"method\",\"path\"],\"properties\":{\"method\":{\"type\":\"string\"},"
              + "\"path\":{\"type\":\"string\"},\"body\":{\"type\":\"string\"},\"session\":{\"type\":\"string\"}}}"),
      new Def("send_test_webhook", "Send a test webhook", true, true,
          "Emit one webhook event for a record of a resource so it is delivered to the mock's receivers.",
          "{\"type\":\"object\",\"required\":[\"resource\",\"record\",\"event\"],\"properties\":{\"resource\":{\"type\":\"string\"},"
              + "\"record\":{\"type\":\"string\"},\"event\":{\"type\":\"string\"},\"session\":{\"type\":\"string\"}}}"));

  private static final Map<String, Def> BY_NAME = new LinkedHashMap<>();
  private static final Map<String, JsonNode> SCHEMAS = new LinkedHashMap<>();

  static {
    ALL.forEach(d -> {
      BY_NAME.put(d.name(), d);
      SCHEMAS.put(d.name(), parse(d.schemaJson()));
    });
  }

  /**
   * Null when the arguments are an object with every required field and each declared field of its declared type;
   * otherwise a short sentence naming the first problem. Semantic rules (session keys, paths) live with the action.
   */
  public static String schemaProblem(Def d, JsonNode args) {
    if (args == null || !args.isObject()) {
      return "the arguments were not a JSON object";
    }
    JsonNode schema = SCHEMAS.get(d.name());
    for (JsonNode required : schema.path("required")) {
      if (!args.hasNonNull(required.asText())) {
        return required.asText() + " is required";
      }
    }
    for (Map.Entry<String, JsonNode> p : schema.path("properties").properties()) {
      JsonNode v = args.get(p.getKey());
      if (v == null || v.isNull()) {
        continue;
      }
      String type = p.getValue().path("type").asText();
      boolean ok = switch (type) {
        case "string" -> v.isTextual();
        case "boolean" -> v.isBoolean();
        case "integer" -> v.isIntegralNumber() && v.canConvertToInt();
        case "array" -> v.isArray();
        case "object" -> v.isObject();
        default -> true;
      };
      if (!ok) {
        return p.getKey() + " must be " + ("integer".equals(type) || "array".equals(type) || "object".equals(type) ? "an " : "a ") + type;
      }
      JsonNode allowed = p.getValue().path("enum");
      if (allowed.isArray() && allowed.size() > 0 && !java.util.stream.StreamSupport.stream(allowed.spliterator(), false).anyMatch(v::equals)) {
        return p.getKey() + " must be one of " + allowed;
      }
    }
    return null;
  }

  public static Optional<Def> find(String name) {
    return Optional.ofNullable(BY_NAME.get(name));
  }

  public static List<ProviderAdapter.Tool> specs() {
    return ALL.stream().map(d -> new ProviderAdapter.Tool(d.name(), d.description(), parse(d.schemaJson()))).toList();
  }

  private static JsonNode parse(String json) {
    try {
      return HttpJson.MAPPER.readTree(json);
    } catch (java.io.IOException e) {
      throw new IllegalStateException(e);
    }
  }

  public record Setting(String tool, String label, String kind, String mode, boolean canAllow) {}

  private final JdbcTemplate jdbc;

  public AgentTools(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  public List<Setting> settings() {
    Map<String, String> stored = new LinkedHashMap<>();
    jdbc.query("SELECT tool, mode FROM agent_tool_settings", rs -> {
      stored.put(rs.getString(1), rs.getString(2));
    });
    return ALL.stream().map(d -> new Setting(d.name(), d.label(), d.act() ? "act" : "read",
        !d.act() ? "allow" : d.canAllow() ? stored.getOrDefault(d.name(), "ask") : "ask", d.canAllow())).toList();
  }

  public Setting set(String tool, String mode) {
    Def d = find(tool).orElseThrow(() -> ApiException.notFound("tool " + tool + " not found"));
    if (!d.act()) {
      throw ApiException.badRequest("BAD_REQUEST", "Reading is always allowed, so it has no setting.");
    }
    if (!"ask".equals(mode) && !"allow".equals(mode)) {
      throw ApiException.badRequest("BAD_REQUEST", "The setting must be ask or allow.");
    }
    if (!d.canAllow() && "allow".equals(mode)) {
      throw ApiException.badRequest("BAD_REQUEST", d.label() + " always asks");
    }
    jdbc.update("INSERT INTO agent_tool_settings (tool, mode) VALUES (?, ?) ON CONFLICT (tool) DO UPDATE SET mode = EXCLUDED.mode",
        tool, mode);
    return settings().stream().filter(s -> s.tool().equals(tool)).findFirst().orElseThrow();
  }

  /** True when this act tool may run without a decision. Reads never come here. */
  public boolean allowedWithoutAsking(String tool) {
    Def d = BY_NAME.get(tool);
    return d != null && d.act() && d.canAllow() && "allow".equals(
        jdbc.query("SELECT mode FROM agent_tool_settings WHERE tool = ?", (rs, i) -> rs.getString(1), tool)
            .stream().findFirst().orElse("ask"));
  }

  static ObjectNode object() {
    return HttpJson.MAPPER.createObjectNode();
  }
}
