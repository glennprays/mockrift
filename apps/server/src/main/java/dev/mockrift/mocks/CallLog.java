package dev.mockrift.mocks;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Writes the call log. Credentials never reach it: Authorization, Cookie, Proxy-Authorization, Idempotency-Key and
 * the access key are dropped from requests, Set-Cookie from responses, and bodies are cut at 16 KiB with a note.
 */
@Repository
public class CallLog {

  public static final int MAX_BODY = 16 * 1024;
  private static final Set<String> HIDDEN_REQUEST = Set.of("authorization", "cookie", "proxy-authorization",
      "idempotency-key", "mockrift-key");
  private static final Set<String> HIDDEN_RESPONSE = Set.of("set-cookie");
  private static final ObjectMapper MAPPER = new ObjectMapper();

  public record Entry(UUID id, UUID mockId, String sessionKey, OffsetDateTime at, String method, String path, int status,
      int durationMs, boolean matched, boolean preview, String endpointId, String responseId, int revision,
      List<String> scenarios, Map<String, Object> explanation, JsonNode request, JsonNode response) {}

  private final JdbcTemplate jdbc;
  private final Clock clock;

  public CallLog(JdbcTemplate jdbc, Clock clock) {
    this.jdbc = jdbc;
    this.clock = clock;
  }

  public UUID record(UUID mockId, String sessionKey, CallRequest req, CallOutcome out, int durationMs, boolean preview,
      int revision) {
    UUID id = UUID.randomUUID();
    ObjectNode request = MAPPER.createObjectNode();
    request.set("headers", MAPPER.valueToTree(redact(req.headers(), HIDDEN_REQUEST)));
    request.set("query", MAPPER.valueToTree(req.query()));
    body(request, req.body());
    ObjectNode response = MAPPER.createObjectNode();
    response.set("headers", MAPPER.valueToTree(redact(out.headers(), HIDDEN_RESPONSE)));
    body(response, out.body());
    if (out.fault() != CallOutcome.Fault.NONE) {
      response.put("fault", out.fault().name().toLowerCase(Locale.ROOT));
    }
    if (out.delayMs() > 0) {
      response.put("delayMs", out.delayMs());
    }
    jdbc.update("INSERT INTO mock_calls (id, mock_id, session_key, occurred_at, method, path, status, duration_ms, matched, "
            + "preview, endpoint_id, response_id, revision, scenarios, explanation, request, response) "
            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::uuid, ?::uuid, ?, ?::jsonb, ?::jsonb, ?::jsonb, ?::jsonb)",
        id, mockId, sessionKey, OffsetDateTime.now(clock), req.method(), cut(req.path(), 1024), out.status(), durationMs,
        out.matched(), preview, out.endpointId(), out.responseId(), revision, MAPPER.valueToTree(out.scenarios()).toString(),
        out.explanation() == null ? null : MAPPER.valueToTree(out.explanation()).toString(), request.toString(),
        response.toString());
    return id;
  }

  public List<Entry> forMock(UUID mockId, String endpointId, String sessionKey, boolean unmatchedOnly, int limit) {
    return jdbc.query("SELECT id, mock_id, session_key, occurred_at, method, path, status, duration_ms, matched, preview, "
            + "endpoint_id, response_id, revision, scenarios::text, explanation::text, request::text, response::text "
            + "FROM mock_calls WHERE mock_id = ? AND (?::uuid IS NULL OR endpoint_id = ?::uuid) "
            + "AND (?::text IS NULL OR session_key = ?::text) AND (NOT ? OR matched = false) "
            + "ORDER BY occurred_at DESC, id DESC LIMIT ?",
        (rs, i) -> map(rs), mockId, endpointId, endpointId, sessionKey, sessionKey, unmatchedOnly, limit);
  }

  public java.util.Optional<Entry> find(UUID callId) {
    return jdbc.query("SELECT id, mock_id, session_key, occurred_at, method, path, status, duration_ms, matched, preview, "
            + "endpoint_id, response_id, revision, scenarios::text, explanation::text, request::text, response::text "
            + "FROM mock_calls WHERE id = ?", (rs, i) -> map(rs), callId).stream().findFirst();
  }

  @SuppressWarnings("unchecked")
  private Entry map(java.sql.ResultSet rs) throws java.sql.SQLException {
    try {
      String explanation = rs.getString(15);
      return new Entry(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3),
          rs.getObject(4, OffsetDateTime.class), rs.getString(5), rs.getString(6), rs.getInt(7), rs.getInt(8),
          rs.getBoolean(9), rs.getBoolean(10), rs.getString(11), rs.getString(12), rs.getInt(13),
          MAPPER.readValue(rs.getString(14), List.class),
          explanation == null ? null : MAPPER.readValue(explanation, Map.class),
          MAPPER.readTree(rs.getString(16)), MAPPER.readTree(rs.getString(17)));
    } catch (java.io.IOException e) {
      throw new java.sql.SQLException(e);
    }
  }

  private static void body(ObjectNode node, byte[] body) {
    String text = body == null ? "" : new String(body, StandardCharsets.UTF_8);
    boolean truncated = text.length() > MAX_BODY;
    node.put("body", truncated ? text.substring(0, MAX_BODY) : text);
    node.put("truncated", truncated);
  }

  private static Map<String, String> redact(Map<String, String> headers, Set<String> hidden) {
    Map<String, String> out = new java.util.TreeMap<>();
    headers.forEach((k, v) -> {
      if (!hidden.contains(k.toLowerCase(Locale.ROOT))) {
        out.put(k, v);
      }
    });
    return out;
  }

  private static String cut(String s, int max) {
    return s.length() <= max ? s : s.substring(0, max);
  }
}
