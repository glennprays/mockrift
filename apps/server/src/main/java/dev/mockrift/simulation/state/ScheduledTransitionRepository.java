package dev.mockrift.simulation.state;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * JDBC access to scheduled_transitions. Each instance has an ordered chain
 * (seq 0..n); only one step is PENDING at a time, later steps wait as
 * WAITING until the previous one commits.
 */
@Repository
public class ScheduledTransitionRepository {

  private final JdbcTemplate jdbc;

  public ScheduledTransitionRepository(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  public void insert(UUID id, UUID instanceId, int seq, String expected, String target, OffsetDateTime dueAt,
      String status, TransitionEmit emit) {
    jdbc.update(
        "INSERT INTO scheduled_transitions (id, instance_id, seq, expected_state, target_state, due_at, status, "
            + "emit_webhook, emit_event_type, emit_url, emit_max_attempts, emit_initial_delay_ms, "
            + "emit_max_delay_ms, emit_timeout_ms, emit_duplicates) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
        id, instanceId, seq, expected, target, dueAt, status,
        emit == null ? null : emit.webhook(), emit == null ? null : emit.eventType(),
        emit == null ? null : emit.url(), emit == null ? null : emit.maxAttempts(),
        emit == null ? null : emit.initialDelayMs(), emit == null ? null : emit.maxDelayMs(),
        emit == null ? null : emit.timeoutMs(), emit == null ? null : emit.duplicates());
  }

  /**
   * Row-locks up to limit PENDING transitions due at or before now, skipping
   * rows another transaction holds. Must run inside a transaction; the locks
   * last until it ends.
   */
  public List<DueTransition> claimDue(OffsetDateTime now, int limit) {
    return jdbc.query(
        "SELECT t.id, t.instance_id, t.seq, t.expected_state, t.target_state, t.emit_webhook, t.emit_event_type, "
            + "t.emit_url, t.emit_max_attempts, t.emit_initial_delay_ms, t.emit_max_delay_ms, t.emit_timeout_ms, t.emit_duplicates, "
            + "i.run_id, i.entity_type, i.entity_key "
            + "FROM scheduled_transitions t JOIN simulation_instances i ON i.id = t.instance_id "
            + "WHERE t.status = 'PENDING' AND t.due_at <= ? ORDER BY t.due_at, t.id LIMIT ? "
            + "FOR UPDATE OF t SKIP LOCKED",
        (rs, n) -> {
          String webhook = rs.getString("emit_webhook");
          TransitionEmit emit = webhook == null ? null : new TransitionEmit(webhook,
              rs.getString("emit_event_type"), rs.getString("emit_url"), rs.getInt("emit_max_attempts"),
              rs.getInt("emit_initial_delay_ms"), rs.getInt("emit_max_delay_ms"), rs.getInt("emit_timeout_ms"), rs.getInt("emit_duplicates"));
          return new DueTransition(
              rs.getObject("id", UUID.class),
              rs.getObject("instance_id", UUID.class),
              rs.getInt("seq"),
              rs.getString("expected_state"),
              rs.getString("target_state"),
              rs.getObject("run_id", UUID.class),
              rs.getString("entity_type"),
              rs.getString("entity_key"),
              emit);
        },
        now, limit);
  }

  /** Marks a claimed transition DONE or SKIPPED. */
  public void complete(UUID id, String status, OffsetDateTime now) {
    jdbc.update("UPDATE scheduled_transitions SET status = ?, completed_at = ? WHERE id = ?", status, now, id);
  }

  /** Makes the next step of the chain claimable; a no-op at the end of the chain. */
  public void promoteNext(UUID instanceId, int seq) {
    jdbc.update(
        "UPDATE scheduled_transitions SET status = 'PENDING' WHERE instance_id = ? AND seq = ? AND status = 'WAITING'",
        instanceId, seq);
  }

  public void cancelRest(UUID instanceId, OffsetDateTime now) {
    jdbc.update(
        "UPDATE scheduled_transitions SET status = 'CANCELLED', completed_at = ? "
            + "WHERE instance_id = ? AND status IN ('PENDING', 'WAITING')",
        now, instanceId);
  }

  public int cancelForRun(UUID runId, OffsetDateTime now) {
    return jdbc.update(
        "UPDATE scheduled_transitions SET status = 'CANCELLED', completed_at = ? "
            + "WHERE status IN ('PENDING', 'WAITING') "
            + "AND instance_id IN (SELECT id FROM simulation_instances WHERE run_id = ?)",
        now, runId);
  }
}
