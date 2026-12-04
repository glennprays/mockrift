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
            + "lease_until = NULL WHERE status = 'LEASED' AND lease_until < ? AND attempts >= max_attempts AND duplicates_sent = 0",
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
            + " d.timeout_ms, d.duplicates, d.duplicates_sent, e.event_id, e.payload, r.sandbox_id, r.seed, r.id AS run_id",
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
            rs.getObject("sandbox_id", UUID.class),
            rs.getLong("seed"),
            rs.getInt("duplicates"),
            rs.getInt("duplicates_sent"),
            rs.getObject("run_id", UUID.class)),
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

  public record AttemptView(String attemptId, String eventId, String payload, OffsetDateTime startedAt, String outcome,
      Integer responseCode, Long durationMs) {}

  /** Attempts of one event, oldest first; empty when the event does not belong to the sandbox. */
  public List<AttemptView> attempts(UUID sandboxId, String eventId) {
    return jdbc.query(
        "SELECT a.attempt_id, e.event_id, e.payload, a.started_at, a.outcome, a.response_code, a.duration_ms "
            + "FROM delivery_attempts a JOIN delivery_jobs j ON j.id = a.job_id "
            + "JOIN webhook_events e ON e.id = j.event_id JOIN simulation_runs r ON r.id = e.run_id "
            + "WHERE e.event_id = ? AND r.sandbox_id = ? ORDER BY a.started_at, a.id",
        (rs, n) -> {
          int code = rs.getInt("response_code");
          Integer responseCode = rs.wasNull() ? null : code;
          long ms = rs.getLong("duration_ms");
          Long duration = rs.wasNull() ? null : ms;
          return new AttemptView(rs.getString("attempt_id"), rs.getString("event_id"), rs.getString("payload"),
              rs.getObject("started_at", OffsetDateTime.class), rs.getString("outcome"), responseCode, duration);
        },
        eventId, sandboxId);
  }

  /** A runtime duplicate switch raises the job's duplicate count (never lowers it). */
  public void raiseDuplicates(UUID jobId, int duplicates) {
    jdbc.update("UPDATE delivery_jobs SET duplicates = GREATEST(duplicates, ?) WHERE id = ?", duplicates, jobId);
  }

  /** Sends the next duplicate: the job is immediately due again; the logical event was already delivered. */
  public boolean finishDuplicate(UUID jobId, String workerId, OffsetDateTime dueAt) {
    return jdbc.update(
        "UPDATE delivery_jobs SET status = 'PENDING', due_at = ?, duplicates_sent = duplicates_sent + 1, "
            + "lease_owner = NULL, lease_until = NULL, last_error_code = NULL "
            + "WHERE id = ? AND lease_owner = ? AND status = 'LEASED'",
        dueAt, jobId, workerId) == 1;
  }

  /** Events of a run, newest first, each with its job and latest attempt. */
  public List<DeliveryView> list(UUID runId, int page, int size) {
    return jdbc.query(
        "SELECT e.event_id, e.event_type, e.webhook_name, e.occurred_at, i.entity_type, i.entity_key, "
            + "j.url, j.status, j.attempts, j.max_attempts, j.duplicates, j.duplicates_sent, j.due_at, j.last_error_code, "
            + "(SELECT a.outcome FROM delivery_attempts a WHERE a.job_id = j.id ORDER BY a.started_at DESC LIMIT 1) AS last_outcome, "
            + "(SELECT a.response_code FROM delivery_attempts a WHERE a.job_id = j.id ORDER BY a.started_at DESC LIMIT 1) AS last_code "
            + "FROM webhook_events e JOIN simulation_instances i ON i.id = e.instance_id "
            + "JOIN delivery_jobs j ON j.event_id = e.id WHERE e.run_id = ? "
            + "ORDER BY e.occurred_at DESC, e.id OFFSET ? LIMIT ?",
        (rs, n) -> {
          int code = rs.getInt("last_code");
          Integer lastCode = rs.wasNull() ? null : code;
          return new DeliveryView(rs.getString("event_id"), rs.getString("event_type"),
              rs.getString("webhook_name"), rs.getString("entity_type"), rs.getString("entity_key"),
              rs.getString("url"), rs.getString("status"), rs.getInt("attempts"), rs.getInt("max_attempts"),
              rs.getObject("occurred_at", OffsetDateTime.class), rs.getObject("due_at", OffsetDateTime.class),
              rs.getString("last_error_code"), rs.getString("last_outcome"), lastCode,
              rs.getInt("duplicates"), rs.getInt("duplicates_sent"));
        },
        runId, (long) page * size, size);
  }

  public long count(UUID runId) {
    Long n = jdbc.queryForObject("SELECT count(*) FROM webhook_events WHERE run_id = ?", Long.class, runId);
    return n == null ? 0 : n;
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
