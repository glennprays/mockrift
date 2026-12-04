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
 * The tools the agent may call and the per-tool policy (ADR-0014). Read tools are always allowed. Act tools ask by
 * default; one may be set to allow, except reset_state, which always asks.
 */
@Component
public class AgentTools {

  public record Def(String name, String label, boolean act, boolean canAllow, String description, String schemaJson) {}

  public static final List<Def> ALL = List.of(
      new Def("read_definition", "Read the definition", false, false,
          "Read the live (published) definition of this mock.", "{\"type\":\"object\",\"properties\":{}}"),
      new Def("read_draft_diff", "Read the draft changes", false, false,
          "Read the open draft's definition and the changes it has against the live revision.",
          "{\"type\":\"object\",\"properties\":{}}"),
      new Def("read_traffic", "Read traffic", false, false,
          "Read recent calls, state changes and webhooks of this mock, newest first.",
          "{\"type\":\"object\",\"properties\":{\"kind\":{\"type\":\"string\",\"enum\":[\"all\",\"call\",\"state\",\"webhook\"]},"
              + "\"unmatched\":{\"type\":\"boolean\"},\"limit\":{\"type\":\"integer\"}}}"),
      new Def("read_deliveries", "Read webhook deliveries", false, false,
          "Read webhook events of the active run with their delivery status and attempts.",
          "{\"type\":\"object\",\"properties\":{\"limit\":{\"type\":\"integer\"}}}"),
      new Def("read_state", "Read an item's state", false, false,
          "Read the state of one item (instance) by entity type and key.",
          "{\"type\":\"object\",\"required\":[\"entityType\",\"entityKey\"],\"properties\":{\"entityType\":{\"type\":\"string\"},"
              + "\"entityKey\":{\"type\":\"string\"}}}"),
      new Def("explain_unmatched", "Explain an unmatched call", false, false,
          "Say why a recorded call matched no endpoint. Takes the key of a call row from read_traffic.",
          "{\"type\":\"object\",\"required\":[\"trafficId\"],\"properties\":{\"trafficId\":{\"type\":\"string\"}}}"),
      new Def("edit_draft", "Edit the draft", true, true,
          "Replace the whole definition of the open draft. Takes the complete new definition object.",
          "{\"type\":\"object\",\"required\":[\"definition\"],\"properties\":{\"definition\":{\"type\":\"object\"}}}"),
      new Def("set_fault", "Switch a fault on or off", true, true,
          "Switch an existing fault of this mock on or off.",
          "{\"type\":\"object\",\"required\":[\"faultId\",\"on\"],\"properties\":{\"faultId\":{\"type\":\"string\"},"
              + "\"on\":{\"type\":\"boolean\"}}}"),
      new Def("create_fault", "Create a fault", true, true,
          "Create a fault switch on this mock. It starts off.",
          "{\"type\":\"object\",\"required\":[\"kind\",\"rule\"],\"properties\":{\"kind\":{\"type\":\"string\"},"
              + "\"rule\":{\"type\":\"string\"},\"n\":{\"type\":\"integer\"},\"statusCode\":{\"type\":\"integer\"},"
              + "\"delayMs\":{\"type\":\"integer\"},\"endpointRef\":{\"type\":\"string\"}}}"),
      new Def("send_test_call", "Send a test call", true, true,
          "Send one HTTP call from the server to this mock, as Try it does.",
          "{\"type\":\"object\",\"required\":[\"method\",\"path\"],\"properties\":{\"method\":{\"type\":\"string\"},"
              + "\"path\":{\"type\":\"string\"},\"body\":{\"type\":\"string\"}}}"),
      new Def("publish_draft", "Publish the draft", true, true,
          "Publish the open draft. A change that clears state always asks first.",
          "{\"type\":\"object\",\"properties\":{}}"),
      new Def("reset_state", "Reset state", true, false,
          "Reset the mock's state: ends the active run and starts a clean one on the same revision.",
          "{\"type\":\"object\",\"properties\":{}}"));

  private static final Map<String, Def> BY_NAME = new LinkedHashMap<>();

  static {
    ALL.forEach(d -> BY_NAME.put(d.name(), d));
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
      throw ApiException.badRequest("BAD_REQUEST", "reading is always allowed");
    }
    if (!"ask".equals(mode) && !"allow".equals(mode)) {
      throw ApiException.badRequest("BAD_REQUEST", "mode must be ask or allow");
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
