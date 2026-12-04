package dev.mockrift.simulation.log;

import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/**
 * JDBC insert/query for mock_request_log. Plain JdbcTemplate: the log is
 * write-heavy, read-light, and needs no aggregate semantics.
 */
@Repository
public class MockRequestLogRepository {

  private static final RowMapper<MockRequestLog> MAPPER = (rs, n) -> {
    MockRequestLog e = new MockRequestLog();
    e.id = rs.getLong("id");
    e.sandboxId = UUID.fromString(rs.getString("sandbox_id"));
    int rev = rs.getInt("revision");
    e.revision = rs.wasNull() ? null : rev;
    e.matched = rs.getBoolean("matched");
    e.endpointRef = rs.getString("endpoint_ref");
    e.method = rs.getString("method");
    e.url = rs.getString("url");
    e.status = rs.getInt("status");
    e.latencyMs = rs.getInt("latency_ms");
    e.requestJson = rs.getString("request_json");
    e.responseJson = rs.getString("response_json");
    e.occurredAt = rs.getObject("occurred_at", java.time.OffsetDateTime.class);
    return e;
  };

  private final JdbcTemplate jdbc;

  public MockRequestLogRepository(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  public void insert(MockRequestLog entry) {
    jdbc.update(
        "INSERT INTO mock_request_log (sandbox_id, revision, matched, endpoint_ref, method, url, status, latency_ms, request_json, response_json, occurred_at) "
            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
        entry.sandboxId, entry.revision, entry.matched, entry.endpointRef, entry.method,
        entry.url, entry.status, entry.latencyMs, entry.requestJson, entry.responseJson,
        entry.occurredAt);
  }

  /**
   * Deletes up to {@code limit} entries older than {@code cutoff}. No index on occurred_at on purpose: the table is
   * bounded by this purge itself, so the subselect scan over 500-row batches is acceptable.
   */
  public int purgeOlderThan(java.time.OffsetDateTime cutoff, int limit) {
    return jdbc.update(
        "DELETE FROM mock_request_log WHERE id IN "
            + "(SELECT id FROM mock_request_log WHERE occurred_at < ? ORDER BY occurred_at, id LIMIT ?)",
        cutoff, limit);
  }

  public List<MockRequestLog> findBySandbox(UUID sandboxId, Boolean matched, int page, int size) {
    String where = matched == null
        ? "sandbox_id = ?"
        : "sandbox_id = ? AND matched = ?";
    Object[] args = matched == null
        ? new Object[] {sandboxId}
        : new Object[] {sandboxId, matched};
    return jdbc.query(
        "SELECT * FROM mock_request_log WHERE " + where
            + " ORDER BY occurred_at DESC, id DESC OFFSET ? LIMIT ?",
        MAPPER, append(args, (long) page * size, size));
  }

  public java.util.Optional<MockRequestLog> findOne(UUID sandboxId, long id) {
    return jdbc.query("SELECT * FROM mock_request_log WHERE sandbox_id = ? AND id = ?", MAPPER, sandboxId, id)
        .stream().findFirst();
  }

  public long countBySandbox(UUID sandboxId, Boolean matched) {
    String where = matched == null
        ? "sandbox_id = ?"
        : "sandbox_id = ? AND matched = ?";
    Object[] args = matched == null
        ? new Object[] {sandboxId}
        : new Object[] {sandboxId, matched};
    Long count = jdbc.queryForObject("SELECT count(*) FROM mock_request_log WHERE " + where, Long.class, args);
    return count == null ? 0 : count;
  }

  private static Object[] append(Object[] base, Object... extra) {
    Object[] all = new Object[base.length + extra.length];
    System.arraycopy(base, 0, all, 0, base.length);
    System.arraycopy(extra, 0, all, base.length, extra.length);
    return all;
  }
}
