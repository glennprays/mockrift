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
      String status) {
    jdbc.update(
        "INSERT INTO scheduled_transitions (id, instance_id, seq, expected_state, target_state, due_at, status) "
            + "VALUES (?, ?, ?, ?, ?, ?, ?)",
        id, instanceId, seq, expected, target, dueAt, status);
  }

  /**
   * Row-locks up to limit PENDING transitions due at or before now, skipping
   * rows another transaction holds. Must run inside a transaction; the locks
   * last until it ends.
   */
  public List<DueTransition> claimDue(OffsetDateTime now, int limit) {
    return jdbc.query(
        "SELECT id, instance_id, seq, expected_state, target_state FROM scheduled_transitions "
            + "WHERE status = 'PENDING' AND due_at <= ? ORDER BY due_at, id LIMIT ? FOR UPDATE SKIP LOCKED",
        (rs, n) -> new DueTransition(
            rs.getObject("id", UUID.class),
            rs.getObject("instance_id", UUID.class),
            rs.getInt("seq"),
            rs.getString("expected_state"),
            rs.getString("target_state")),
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
