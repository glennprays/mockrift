package dev.mockrift.simulation.delivery;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Lease-based claiming and result writes for delivery_jobs (ADR-0008). A claim
 * must be committed before any HTTP I/O; results are written in a second
 * transaction guarded by lease ownership.
 */
@Repository
public class DeliveryRepository {

  private final JdbcTemplate jdbc;

  public DeliveryRepository(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  /**
   * Leases up to limit jobs that are PENDING and due, or LEASED with an
   * expired lease (a crashed or stalled worker). Claiming counts as an
   * attempt, so a job that keeps killing its worker cannot loop forever:
   * an expired lease with no attempts left is marked DEAD instead.
   */
  public List<DueJob> claim(String workerId, OffsetDateTime now, OffsetDateTime leaseUntil, int limit) {
    jdbc.update(
        "UPDATE delivery_jobs SET status = 'DEAD', last_error_code = 'LEASE_EXPIRED', lease_owner = NULL, "
            + "lease_until = NULL WHERE status = 'LEASED' AND lease_until < ? AND attempts >= max_attempts",
        now);
    return jdbc.query(
        "WITH chosen AS ("
            + " SELECT id FROM delivery_jobs"
            + " WHERE (status = 'PENDING' AND due_at <= ?) OR (status = 'LEASED' AND lease_until < ?)"
            + " ORDER BY due_at, id FOR UPDATE SKIP LOCKED LIMIT ?)"
            + " UPDATE delivery_jobs d SET status = 'LEASED', lease_owner = ?, lease_until = ?, attempts = d.attempts + 1"
            + " FROM chosen, webhook_events e, simulation_runs r"
            + " WHERE d.id = chosen.id AND e.id = d.event_id AND r.id = e.run_id"
            + " RETURNING d.id, d.url, d.attempts, d.max_attempts, d.initial_delay_ms, d.max_delay_ms,"
            + " d.timeout_ms, e.event_id, e.payload, r.sandbox_id",
        (rs, n) -> new DueJob(
            rs.getObject("id", UUID.class),
            rs.getString("url"),
            rs.getInt("attempts"),
            rs.getInt("max_attempts"),
            rs.getInt("initial_delay_ms"),
            rs.getInt("max_delay_ms"),
            rs.getInt("timeout_ms"),
            rs.getString("event_id"),
            rs.getString("payload"),
            rs.getObject("sandbox_id", UUID.class)),
        now, now, limit, workerId, leaseUntil);
  }

  /**
   * Writes a job's result if this worker still holds the lease; returns false
   * when the lease was lost (expired and recovered, or the job was cancelled),
   * in which case the result is discarded. dueAt is set only for a retry.
   */
  public boolean finish(UUID jobId, String workerId, String status, OffsetDateTime dueAt, String errorCode) {
    return jdbc.update(
        "UPDATE delivery_jobs SET status = ?, due_at = COALESCE(?, due_at), lease_owner = NULL, lease_until = NULL, "
            + "last_error_code = ? WHERE id = ? AND lease_owner = ? AND status = 'LEASED'",
        status, dueAt, errorCode, jobId, workerId) == 1;
  }

  /** Records an attempt that happened on the wire, whether or not its result could be applied to the job. */
  public void insertAttempt(UUID jobId, String attemptId, OffsetDateTime startedAt, OffsetDateTime finishedAt,
      String outcome, Integer responseCode, long durationMs) {
    jdbc.update(
        "INSERT INTO delivery_attempts (id, job_id, attempt_id, started_at, finished_at, outcome, response_code, "
            + "duration_ms) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
        UUID.randomUUID(), jobId, attemptId, startedAt, finishedAt, outcome, responseCode, durationMs);
  }
}
