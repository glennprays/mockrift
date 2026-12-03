package dev.mockrift.simulation.delivery;

import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * JDBC access to the callback outbox (ADR-0008). Events and jobs are written
 * by the transition worker inside its transaction; delivery state lives in
 * delivery_jobs and delivery_attempts.
 */
@Repository
public class OutboxRepository {

  private final JdbcTemplate jdbc;

  public OutboxRepository(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  public void insertEvent(UUID id, UUID runId, UUID instanceId, int transitionSeq, String eventId,
      String webhookName, String eventType, String payload, OffsetDateTime occurredAt) {
    jdbc.update(
        "INSERT INTO webhook_events (id, run_id, instance_id, transition_seq, event_id, webhook_name, "
            + "event_type, payload, occurred_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
        id, runId, instanceId, transitionSeq, eventId, webhookName, eventType, payload, occurredAt);
  }

  public void insertJob(UUID id, UUID eventRowId, String url, OffsetDateTime dueAt, int maxAttempts,
      int initialDelayMs, int maxDelayMs, int timeoutMs, int duplicates) {
    jdbc.update(
        "INSERT INTO delivery_jobs (id, event_id, url, status, due_at, max_attempts, initial_delay_ms, "
            + "max_delay_ms, timeout_ms, duplicates) VALUES (?, ?, ?, 'PENDING', ?, ?, ?, ?, ?, ?)",
        id, eventRowId, url, dueAt, maxAttempts, initialDelayMs, maxDelayMs, timeoutMs, duplicates);
  }

  /**
   * Cancels every undelivered job of a run (PENDING or LEASED). A delivery
   * already in flight may still reach the receiver; its result write is
   * dropped because the job is no longer LEASED.
   */
  public int cancelForRun(UUID runId, OffsetDateTime now) {
    return jdbc.update(
        "UPDATE delivery_jobs SET status = 'CANCELLED', lease_owner = NULL, lease_until = NULL "
            + "WHERE status IN ('PENDING', 'LEASED') "
            + "AND event_id IN (SELECT id FROM webhook_events WHERE run_id = ?)",
        runId);
  }
}
