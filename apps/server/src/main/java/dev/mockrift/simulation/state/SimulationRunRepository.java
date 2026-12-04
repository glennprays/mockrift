package dev.mockrift.simulation.state;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** JDBC access to simulation_runs. Callers own the transaction. */
@Repository
public class SimulationRunRepository {

  private static final RowMapper<SimulationRun> MAPPER = (rs, n) -> new SimulationRun(
      rs.getObject("id", UUID.class),
      rs.getObject("sandbox_id", UUID.class),
      rs.getObject("revision_id", UUID.class),
      rs.getInt("revision"),
      rs.getString("status"),
      rs.getInt("instance_count"),
      rs.getLong("seed"),
      rs.getObject("started_at", OffsetDateTime.class),
      rs.getObject("ended_at", OffsetDateTime.class),
      rs.getObject("reset_from", UUID.class));

  private final JdbcTemplate jdbc;

  public SimulationRunRepository(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  /** Serializes run changes per sandbox until the surrounding transaction ends; unknown ids lock nothing. */
  public void lockSandbox(UUID sandboxId) {
    jdbc.queryForList("SELECT id FROM sandboxes WHERE id = ? FOR NO KEY UPDATE", UUID.class, sandboxId);
  }

  public Optional<SimulationRun> findActive(UUID sandboxId) {
    return jdbc.query(
        "SELECT r.*, v.revision FROM simulation_runs r JOIN sandbox_revisions v ON v.id = r.revision_id "
            + "WHERE r.sandbox_id = ? AND r.status = 'ACTIVE'",
        MAPPER, sandboxId).stream().findFirst();
  }

  public void rebind(UUID sandboxId, UUID revisionId) {
    jdbc.update("UPDATE simulation_runs SET revision_id = ? WHERE sandbox_id = ? AND status = 'ACTIVE'", revisionId, sandboxId);
  }

  /** Ends the sandbox's ACTIVE run, if any; returns the ids of the runs ended. */
  public List<UUID> endActive(UUID sandboxId, OffsetDateTime now) {
    return jdbc.queryForList(
        "UPDATE simulation_runs SET status = 'ENDED', ended_at = ? WHERE sandbox_id = ? AND status = 'ACTIVE' RETURNING id",
        UUID.class, now, sandboxId);
  }

  public void insert(UUID id, UUID sandboxId, UUID revisionId, long seed, UUID resetFrom, OffsetDateTime now) {
    jdbc.update(
        "INSERT INTO simulation_runs (id, sandbox_id, revision_id, status, instance_count, seed, reset_from, "
            + "started_at) VALUES (?, ?, ?, 'ACTIVE', 0, ?, ?, ?)",
        id, sandboxId, revisionId, seed, resetFrom, now);
  }

  /**
   * Counts one more instance against the run's limit. False when the run is
   * not ACTIVE or already at the limit. The row lock it takes also orders a
   * create against a concurrent run end.
   */
  public boolean reserveInstance(UUID runId, int maxInstances) {
    int updated = jdbc.update(
        "UPDATE simulation_runs SET instance_count = instance_count + 1 "
            + "WHERE id = ? AND status = 'ACTIVE' AND instance_count < ?",
        runId, maxInstances);
    return updated == 1;
  }

  public boolean isActive(UUID runId) {
    List<String> status = jdbc.queryForList("SELECT status FROM simulation_runs WHERE id = ?", String.class, runId);
    return !status.isEmpty() && "ACTIVE".equals(status.get(0));
  }
}
