package dev.mockrift.simulation.log;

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
 * One time-ordered feed over what happened to a mock: calls received, state changes, and webhooks. Read model only;
 * the three tables stay the source of truth. Everything older than the request-log retention is left out so the
 * feed never shows a window the log itself no longer holds.
 */
@Repository
public class TrafficRepository {

  public enum Kind {
    CALL("call"), STATE("state"), WEBHOOK("webhook");

    private final String wire;

    Kind(String wire) {
      this.wire = wire;
    }

    public String wire() {
      return wire;
    }

    public static Kind of(String wire) {
      for (Kind k : values()) {
        if (k.wire.equals(wire)) {
          return k;
        }
      }
      throw new IllegalArgumentException("unknown kind " + wire);
    }
  }

  /**
   * label: HTTP method, entity type, or event type. detail: URL, entity key, or receiver URL. state: "from to to" for
   * a state change, delivery status for a webhook. code: HTTP status (call) or last receiver status (webhook).
   * matched: calls only. key: log id, transition id, or event id, which is what the detail endpoints take.
   */
  public record Row(String kind, String key, UUID mockId, String mockName, String mockSlug, OffsetDateTime at,
      String label, String detail, String state, Integer code, Integer ms, Boolean matched, String errorCode) {}

  private final JdbcTemplate jdbc;
  private final Clock clock;
  private final Duration retention;

  public TrafficRepository(JdbcTemplate jdbc, Clock clock,
      @Value("${mockrift.request-log.retention:7d}") Duration retention) {
    this.jdbc = jdbc;
    this.clock = clock;
    this.retention = retention;
  }

  public Duration retention() {
    return retention;
  }

  /** Newest first. Asks for one extra row so the caller can tell whether another page exists. */
  public List<Row> feed(UUID mockId, Kind kind, boolean unmatchedOnly, int page, int size) {
    OffsetDateTime cutoff = OffsetDateTime.now(clock).minus(retention);
    List<String> parts = new ArrayList<>();
    List<Object> args = new ArrayList<>();

    boolean calls = (kind == null || kind == Kind.CALL);
    boolean state = kind == null || kind == Kind.STATE;
    boolean hooks = kind == null || kind == Kind.WEBHOOK;
    if (unmatchedOnly) {
      state = false;
      hooks = false;
      calls = kind == null || kind == Kind.CALL;
    }
    String sandboxFilter = mockId == null ? "" : " AND %s = ?";

    if (calls) {
      parts.add("SELECT 'call' AS kind, l.id::text AS key, l.sandbox_id AS sandbox_id, l.occurred_at AS at, "
          + "l.method AS label, l.url AS detail, NULL::text AS state, l.status AS code, l.latency_ms AS ms, "
          + "l.matched AS matched, NULL::text AS error_code FROM mock_request_log l WHERE l.occurred_at >= ?"
          + (mockId == null ? "" : " AND l.sandbox_id = ?") + (unmatchedOnly ? " AND l.matched = false" : ""));
      args.add(cutoff);
      if (mockId != null) {
        args.add(mockId);
      }
    }
    if (state) {
      parts.add("SELECT 'state', t.id::text, r.sandbox_id, t.completed_at, i.entity_type, i.entity_key, "
          + "t.expected_state || ' to ' || t.target_state, NULL::int, NULL::int, NULL::boolean, NULL::text "
          + "FROM scheduled_transitions t JOIN simulation_instances i ON i.id = t.instance_id "
          + "JOIN simulation_runs r ON r.id = i.run_id WHERE t.status = 'DONE' AND t.completed_at >= ?"
          + (mockId == null ? "" : " AND r.sandbox_id = ?"));
      args.add(cutoff);
      if (mockId != null) {
        args.add(mockId);
      }
    }
    if (hooks) {
      parts.add("SELECT 'webhook', e.event_id, r.sandbox_id, e.occurred_at, e.event_type, j.url, j.status, "
          + "(SELECT a.response_code FROM delivery_attempts a WHERE a.job_id = j.id ORDER BY a.started_at DESC LIMIT 1), "
          + "(SELECT a.duration_ms::int FROM delivery_attempts a WHERE a.job_id = j.id ORDER BY a.started_at DESC LIMIT 1), "
          + "NULL::boolean, j.last_error_code "
          + "FROM webhook_events e JOIN simulation_runs r ON r.id = e.run_id "
          + "JOIN delivery_jobs j ON j.event_id = e.id WHERE e.occurred_at >= ?"
          + (mockId == null ? "" : " AND r.sandbox_id = ?"));
      args.add(cutoff);
      if (mockId != null) {
        args.add(mockId);
      }
    }
    if (parts.isEmpty()) {
      return List.of();
    }
    String sql = "SELECT u.*, s.name AS mock_name, s.slug AS mock_slug FROM (" + String.join(" UNION ALL ", parts)
        + ") u(kind, key, sandbox_id, at, label, detail, state, code, ms, matched, error_code) "
        + "JOIN sandboxes s ON s.id = u.sandbox_id ORDER BY u.at DESC, u.key DESC OFFSET ? LIMIT ?";
    args.add((long) page * size);
    args.add(size + 1);
    return jdbc.query(sql, (rs, n) -> {
      int code = rs.getInt("code");
      Integer codeOrNull = rs.wasNull() ? null : code;
      int ms = rs.getInt("ms");
      Integer msOrNull = rs.wasNull() ? null : ms;
      boolean matched = rs.getBoolean("matched");
      Boolean matchedOrNull = rs.wasNull() ? null : matched;
      return new Row(rs.getString("kind"), rs.getString("key"), rs.getObject("sandbox_id", UUID.class),
          rs.getString("mock_name"), rs.getString("mock_slug"), rs.getObject("at", OffsetDateTime.class),
          rs.getString("label"), rs.getString("detail"), rs.getString("state"), codeOrNull, msOrNull,
          matchedOrNull, rs.getString("error_code"));
    }, args.toArray());
  }
}
