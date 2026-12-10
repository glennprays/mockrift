package dev.mockrift.mocks;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * One time-ordered feed over what happened to mocks: calls (including Send previews), state changes and webhooks.
 * A read model over mock_calls, mock_state_changes and mock_events with their delivery jobs; nothing here is stored
 * twice. Rows older than the retention are left out and purged.
 */
@Repository
public class Traffic {

  /**
   * kind call: label is the method, detail the path, code the status, key the call id.
   * kind state: label is "resource record", detail "FROM to TO", key the change id.
   * kind webhook: label the event type, detail the receiver, state the delivery status, key the event id.
   */
  public record Row(String kind, String key, UUID mockId, String mockName, String mockSlug, OffsetDateTime at, String session,
      String label, String detail, String state, Integer code, Integer ms, Boolean matched, boolean preview,
      List<String> scenarios, String errorCode) {}

  private static final ObjectMapper MAPPER = new ObjectMapper();

  private final JdbcTemplate jdbc;
  private final Clock clock;
  private final Duration retention;

  public Traffic(JdbcTemplate jdbc, Clock clock, @Value("${mockrift.request-log.retention:7d}") Duration retention) {
    this.jdbc = jdbc;
    this.clock = clock;
    this.retention = retention;
  }

  public Duration retention() {
    return retention;
  }

  /** Removes calls and state changes older than the retention; returns how many rows went. */
  public int purge(int batch) {
    OffsetDateTime cutoff = OffsetDateTime.now(clock).minus(retention);
    int n = jdbc.update("DELETE FROM mock_calls WHERE id IN (SELECT id FROM mock_calls WHERE occurred_at < ? LIMIT ?)", cutoff, batch);
    n += jdbc.update("DELETE FROM mock_state_changes WHERE id IN (SELECT id FROM mock_state_changes WHERE occurred_at < ? LIMIT ?)", cutoff, batch);
    return n;
  }

  /** Newest first; asks for one row more than {@code size} so the caller can tell whether another page exists. */
  public List<Row> feed(UUID mockId, String kind, String session, boolean unmatchedOnly, int page, int size) {
    OffsetDateTime cutoff = OffsetDateTime.now(clock).minus(retention);
    boolean calls = kind == null || "call".equals(kind);
    boolean states = (kind == null || "state".equals(kind)) && !unmatchedOnly;
    boolean hooks = (kind == null || "webhook".equals(kind)) && !unmatchedOnly;
    List<String> parts = new ArrayList<>();
    List<Object> args = new ArrayList<>();
    if (calls) {
      parts.add("SELECT 'call' AS kind, c.id::text AS key, c.mock_id, c.occurred_at AS at, c.session_key AS session, c.method AS label, "
          + "c.path AS detail, NULL::text AS state, c.status AS code, c.duration_ms AS ms, c.matched AS matched, c.preview AS preview, "
          + "c.scenarios::text AS scenarios, NULL::text AS error_code FROM mock_calls c WHERE c.occurred_at >= ?"
          + (mockId == null ? "" : " AND c.mock_id = ?") + (session == null ? "" : " AND c.session_key = ?")
          + (unmatchedOnly ? " AND c.matched = false" : ""));
      args.add(cutoff);
      if (mockId != null) {
        args.add(mockId);
      }
      if (session != null) {
        args.add(session);
      }
    }
    if (states) {
      parts.add("SELECT 'state', s.id::text, s.mock_id, s.occurred_at, s.session_key, s.resource_name || ' ' || s.record_id, "
          + "COALESCE(s.from_state, 'new') || ' to ' || s.to_state, NULL::text, NULL::int, NULL::int, NULL::boolean, FALSE, "
          + "s.scenarios::text, NULL::text FROM mock_state_changes s WHERE s.occurred_at >= ?"
          + (mockId == null ? "" : " AND s.mock_id = ?") + (session == null ? "" : " AND s.session_key = ?"));
      args.add(cutoff);
      if (mockId != null) {
        args.add(mockId);
      }
      if (session != null) {
        args.add(session);
      }
    }
    if (hooks) {
      parts.add("SELECT 'webhook', e.event_id, e.mock_id, e.occurred_at, e.session_key, e.event_type, "
          + "COALESCE(j.url, e.callback_url, 'no receiver'), COALESCE(j.status, 'NONE'), "
          + "(SELECT a.response_code FROM mock_delivery_attempts a WHERE a.job_id = j.id ORDER BY a.started_at DESC LIMIT 1), "
          + "(SELECT a.duration_ms::int FROM mock_delivery_attempts a WHERE a.job_id = j.id ORDER BY a.started_at DESC LIMIT 1), "
          + "NULL::boolean, FALSE, e.scenarios::text, j.last_error_code "
          + "FROM mock_events e LEFT JOIN mock_delivery_jobs j ON j.event_row_id = e.id WHERE e.occurred_at >= ?"
          + (mockId == null ? "" : " AND e.mock_id = ?") + (session == null ? "" : " AND e.session_key = ?"));
      args.add(cutoff);
      if (mockId != null) {
        args.add(mockId);
      }
      if (session != null) {
        args.add(session);
      }
    }
    if (parts.isEmpty()) {
      return List.of();
    }
    String sql = "SELECT u.*, m.name AS mock_name, m.slug AS mock_slug FROM (" + String.join(" UNION ALL ", parts)
        + ") u(kind, key, mock_id, at, session, label, detail, state, code, ms, matched, preview, scenarios, error_code) "
        + "JOIN mocks m ON m.id = u.mock_id ORDER BY u.at DESC, u.key DESC OFFSET ? LIMIT ?";
    args.add((long) page * size);
    args.add(size + 1);
    return jdbc.query(sql, (rs, n) -> {
      int code = rs.getInt("code");
      Integer codeOrNull = rs.wasNull() ? null : code;
      int ms = rs.getInt("ms");
      Integer msOrNull = rs.wasNull() ? null : ms;
      boolean matched = rs.getBoolean("matched");
      Boolean matchedOrNull = rs.wasNull() ? null : matched;
      return new Row(rs.getString("kind"), rs.getString("key"), rs.getObject("mock_id", UUID.class), rs.getString("mock_name"),
          rs.getString("mock_slug"), rs.getObject("at", OffsetDateTime.class), rs.getString("session"), rs.getString("label"),
          rs.getString("detail"), rs.getString("state"), codeOrNull, msOrNull, matchedOrNull, rs.getBoolean("preview"),
          names(rs.getString("scenarios")), rs.getString("error_code"));
    }, args.toArray());
  }

  /** The distinct sessions seen in the feed for a mock, for the session filter. */
  public List<String> sessions(UUID mockId) {
    OffsetDateTime cutoff = OffsetDateTime.now(clock).minus(retention);
    return jdbc.queryForList("SELECT session_key FROM mock_calls WHERE occurred_at >= ? AND (?::uuid IS NULL OR mock_id = ?::uuid) "
        + "GROUP BY session_key ORDER BY max(occurred_at) DESC LIMIT 50", String.class, cutoff, mockId, mockId);
  }

  private static List<String> names(String json) {
    if (json == null) {
      return List.of();
    }
    try {
      JsonNode n = MAPPER.readTree(json);
      List<String> out = new ArrayList<>();
      n.forEach(x -> out.add(x.asText()));
      return out;
    } catch (java.io.IOException e) {
      return List.of();
    }
  }

  /**
   * An unsaved endpoint definition built from a logged call: method, the path with id-looking segments turned into
   * {id}, the call's headers and body as the example request, and a 200 default response.
   */
  public ObjectNode asEndpoint(CallLog.Entry call) {
    var f = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance;
    ObjectNode ep = f.objectNode();
    String path = ImportAnalyzer.templatePath(call.path());
    ep.put("name", "");
    ep.put("method", call.method());
    ep.put("path", path);
    ObjectNode data = ep.putObject("data");
    data.put("action", "none");
    data.putNull("resourceId");
    data.putObject("mapping");
    data.put("callbackFrom", "none");
    ArrayNode responses = ep.putArray("responses");
    ObjectNode r = responses.addObject();
    r.put("name", "");
    r.put("status", 200);
    r.put("delayMs", 0);
    r.putObject("headers").put("Content-Type", "application/json");
    r.putObject("body");
    r.putNull("rule");
    ObjectNode example = r.putObject("exampleRequest");
    ObjectNode headers = example.putObject("headers");
    call.request().path("headers").fields().forEachRemaining(e -> {
      String k = e.getKey().toLowerCase(java.util.Locale.ROOT);
      if (!List.of("host", "content-length", "connection", "user-agent", "accept-encoding", "mockrift-session").contains(k)) {
        headers.put(e.getKey(), e.getValue().asText());
      }
    });
    String body = call.request().path("body").asText("");
    if (!body.isEmpty() && !call.request().path("truncated").asBoolean(false)) {
      try {
        example.set("body", MAPPER.readTree(body));
      } catch (java.io.IOException e) {
        example.put("body", body);
      }
    } else {
      example.putNull("body");
    }
    ObjectNode idem = ep.putObject("idempotency");
    idem.put("mode", "off");
    idem.put("header", "Idempotency-Key");
    idem.put("ttlSeconds", 86400);
    idem.put("conflictStatus", 409);
    return ep;
  }
}
