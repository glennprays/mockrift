package dev.mockrift.simulation.state;

import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** JDBC access to idempotency_records. Callers own the transaction. */
@Repository
public class IdempotencyRepository {

  private static final RowMapper<IdempotencyRecord> MAPPER = (rs, n) -> {
    int rawStatus = rs.getInt("response_status");
    Integer status = rs.wasNull() ? null : rawStatus; // wasNull() refers to the column read just before
    return new IdempotencyRecord(
        rs.getObject("id", UUID.class),
        rs.getObject("instance_id", UUID.class),
        rs.getString("request_hash"),
        status,
        rs.getString("response_headers"),
        rs.getBytes("response_body"),
        rs.getObject("expires_at", OffsetDateTime.class));
  };

  private final JdbcTemplate jdbc;

  public IdempotencyRepository(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  /**
   * Inserts the record, or returns the existing row for (run, key) after waiting
   * for a concurrent holder to commit. The caller compares the returned id with
   * the one it passed to tell which happened.
   */
  public IdempotencyRecord claim(UUID id, UUID runId, String keyHash, String requestHash, UUID instanceId,
      OffsetDateTime now, OffsetDateTime expiresAt) {
    return jdbc.queryForObject(
        "INSERT INTO idempotency_records (id, run_id, key_hash, request_hash, instance_id, created_at, expires_at) "
            + "VALUES (?, ?, ?, ?, ?, ?, ?) "
            + "ON CONFLICT (run_id, key_hash) DO UPDATE SET key_hash = idempotency_records.key_hash "
            + "RETURNING id, instance_id, request_hash, response_status, response_headers, response_body, expires_at",
        MAPPER, id, runId, keyHash, requestHash, instanceId, now, expiresAt);
  }

  /** Reuses an expired record for a new instance; call only while holding its row lock from claim. */
  public void takeOver(UUID id, String requestHash, UUID instanceId, OffsetDateTime now, OffsetDateTime expiresAt) {
    jdbc.update(
        "UPDATE idempotency_records SET request_hash = ?, instance_id = ?, response_status = NULL, "
            + "response_headers = NULL, response_body = NULL, completed_at = NULL, created_at = ?, expires_at = ? "
            + "WHERE id = ?",
        requestHash, instanceId, now, expiresAt, id);
  }

  /** Stores the first response once; false when one is already stored. */
  public boolean storeResponse(UUID id, int status, String headersJson, byte[] body, OffsetDateTime now) {
    return jdbc.update(
        "UPDATE idempotency_records SET response_status = ?, response_headers = ?, response_body = ?, completed_at = ? "
            + "WHERE id = ? AND response_status IS NULL",
        status, headersJson, body, now, id) == 1;
  }

  public int purgeExpired(OffsetDateTime now, int limit) {
    return jdbc.update(
        "DELETE FROM idempotency_records WHERE id IN "
            + "(SELECT id FROM idempotency_records WHERE expires_at <= ? ORDER BY expires_at LIMIT ?)",
        now, limit);
  }
}
