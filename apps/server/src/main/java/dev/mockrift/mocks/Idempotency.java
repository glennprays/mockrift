package dev.mockrift.mocks;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Idempotency-Key handling per mock, session and endpoint. Within the call's transaction a transaction-scoped
 * advisory lock on (mock, session, endpoint, key) serializes concurrent calls with the same key, so the second one
 * sees the first one's stored response. The key itself is stored only as a hash.
 */
@Service
public class Idempotency {

  private static final ObjectMapper MAPPER = new ObjectMapper();

  public enum Kind { NONE, REPLAY, CONFLICT, MISSING }

  public record Decision(Kind kind, CallOutcome outcome, String keyHash, String bodyHash) {}

  private final JdbcTemplate jdbc;
  private final Clock clock;

  public Idempotency(JdbcTemplate jdbc, Clock clock) {
    this.jdbc = jdbc;
    this.clock = clock;
  }

  public Decision check(UUID mockId, String session, JsonNode endpoint, CallRequest req) {
    JsonNode cfg = endpoint.path("idempotency");
    String mode = cfg.path("mode").asText("off");
    if ("off".equals(mode)) {
      return new Decision(Kind.NONE, null, null, null);
    }
    String key = req.header(cfg.path("header").asText("Idempotency-Key"));
    if (key == null || key.isBlank()) {
      return "required".equals(mode)
          ? new Decision(Kind.MISSING, error(400, "idempotency_key_required", "This endpoint needs an " + cfg.path("header").asText("Idempotency-Key") + " header."), null, null)
          : new Decision(Kind.NONE, null, null, null);
    }
    if (key.length() > 255) {
      return new Decision(Kind.MISSING, error(400, "idempotency_key_invalid", "The key is longer than 255 characters."), null, null);
    }
    String keyHash = CallService.hash(key);
    String bodyHash = CallService.hash(canonical(req));
    String endpointId = endpoint.path("id").asText();
    jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", rs -> { }, mockId + "|" + session + "|" + endpointId + "|" + keyHash);
    Optional<Object[]> stored = jdbc.query("SELECT body_hash, status, headers::text, body FROM mock_idempotency "
            + "WHERE mock_id = ? AND session_key = ? AND endpoint_id = ?::uuid AND key_hash = ? AND expires_at > ?",
        (rs, i) -> new Object[] {rs.getString(1), rs.getInt(2), rs.getString(3), rs.getString(4)},
        mockId, session, endpointId, keyHash, OffsetDateTime.now(clock)).stream().findFirst();
    if (stored.isEmpty()) {
      return new Decision(Kind.NONE, null, keyHash, bodyHash);
    }
    Object[] row = stored.get();
    if (bodyHash.equals(row[0])) {
      Map<String, String> headers = headers((String) row[2]);
      headers.put("Idempotent-Replayed", "true");
      return new Decision(Kind.REPLAY, new CallOutcome((Integer) row[1], headers, ((String) row[3]).getBytes(StandardCharsets.UTF_8), 0,
          CallOutcome.Fault.NONE, true, endpointId, null, java.util.List.of(), null, session, null), keyHash, bodyHash);
    }
    int status = cfg.path("conflictStatus").asInt(409);
    CallOutcome conflict;
    if (cfg.has("conflictBody") && !cfg.get("conflictBody").isNull()) {
      JsonNode b = cfg.get("conflictBody");
      Map<String, String> h = new LinkedHashMap<>();
      h.put("Content-Type", b.isTextual() ? "text/plain; charset=utf-8" : "application/json");
      conflict = new CallOutcome(status, h, (b.isTextual() ? b.asText() : b.toString()).getBytes(StandardCharsets.UTF_8), 0,
          CallOutcome.Fault.NONE, true, endpointId, null, java.util.List.of(), null, session, null);
    } else {
      conflict = error(status, "idempotency_key_reused", "This key was already used with a different request.");
    }
    return new Decision(Kind.CONFLICT, conflict, keyHash, bodyHash);
  }

  public void store(UUID mockId, String session, JsonNode endpoint, Decision d, CallOutcome outcome) {
    if (d.keyHash() == null || d.kind() != Kind.NONE) {
      return;
    }
    OffsetDateTime now = OffsetDateTime.now(clock);
    int ttl = endpoint.path("idempotency").path("ttlSeconds").asInt(86400);
    Map<String, String> headers = new LinkedHashMap<>(outcome.headers());
    jdbc.update("INSERT INTO mock_idempotency (mock_id, session_key, endpoint_id, key_hash, body_hash, status, headers, body, created_at, expires_at) "
            + "VALUES (?, ?, ?::uuid, ?, ?, ?, ?::jsonb, ?, ?, ?) ON CONFLICT DO NOTHING", mockId, session, endpoint.path("id").asText(),
        d.keyHash(), d.bodyHash(), outcome.status(), json(headers), outcome.bodyText(), now, now.plusSeconds(ttl));
  }

  public int purgeExpired(int limit) {
    return jdbc.update("DELETE FROM mock_idempotency WHERE ctid IN (SELECT ctid FROM mock_idempotency WHERE expires_at < ? LIMIT ?)",
        OffsetDateTime.now(clock), limit);
  }

  /** The request without the key: method, path, query and body, so a retry with the same payload matches. */
  private static String canonical(CallRequest req) {
    return req.method() + "\n" + req.path() + "\n" + new java.util.TreeMap<>(req.query()) + "\n"
        + (req.body() == null ? "" : new String(req.body(), StandardCharsets.UTF_8));
  }

  private static CallOutcome error(int status, String code, String message) {
    Map<String, String> h = new LinkedHashMap<>();
    h.put("Content-Type", "application/json");
    String json = "{\"error\":\"" + code + "\",\"message\":\"" + message.replace("\"", "'") + "\"}";
    return new CallOutcome(status, h, json.getBytes(StandardCharsets.UTF_8), 0, CallOutcome.Fault.NONE, true, null, null,
        java.util.List.of(), null, null, null);
  }

  @SuppressWarnings("unchecked")
  private static Map<String, String> headers(String json) {
    try {
      return new LinkedHashMap<>(MAPPER.readValue(json, Map.class));
    } catch (java.io.IOException e) {
      return new LinkedHashMap<>();
    }
  }

  private static String json(Object o) {
    try {
      return MAPPER.writeValueAsString(o);
    } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
      throw new IllegalStateException(e);
    }
  }
}
