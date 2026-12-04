package dev.mockrift.simulation.state;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** JDBC access to simulation_instances. Callers own the transaction. */
@Repository
public class SimulationInstanceRepository {

  private static final RowMapper<SimulationInstance> MAPPER = (rs, n) -> new SimulationInstance(
      rs.getObject("id", UUID.class),
      rs.getObject("run_id", UUID.class),
      rs.getString("entity_type"),
      rs.getString("entity_key"),
      rs.getString("state"),
      rs.getLong("version"),
      rs.getObject("created_at", OffsetDateTime.class),
      rs.getObject("updated_at", OffsetDateTime.class));

  private static final RowMapper<InstanceView> VIEW_MAPPER = (rs, n) -> {
    String nextState = rs.getString("next_state");
    NextTransition next = nextState == null
        ? null
        : new NextTransition(nextState, rs.getObject("next_due_at", OffsetDateTime.class));
    return new InstanceView(MAPPER.mapRow(rs, n), next);
  };

  private final JdbcTemplate jdbc;

  public SimulationInstanceRepository(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  public void insert(SimulationInstance i) {
    jdbc.update(
        "INSERT INTO simulation_instances (id, run_id, entity_type, entity_key, state, version, created_at, updated_at) "
            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
        i.id(), i.runId(), i.entityType(), i.entityKey(), i.state(), i.version(), i.createdAt(), i.updatedAt());
  }

  public Optional<SimulationInstance> find(UUID runId, String entityType, String entityKey) {
    return jdbc.query(
        "SELECT * FROM simulation_instances WHERE run_id = ? AND entity_type = ? AND entity_key = ?",
        MAPPER, runId, entityType, entityKey).stream().findFirst();
  }

  /** Moves the instance to target only if it is still in expected; false when it was not. */
  public boolean compareAndSetState(UUID instanceId, String expected, String target, OffsetDateTime now) {
    int updated = jdbc.update(
        "UPDATE simulation_instances SET state = ?, version = version + 1, updated_at = ? WHERE id = ? AND state = ?",
        target, now, instanceId, expected);
    return updated == 1;
  }

  /** Newest first, each with its PENDING transition if any. */
  public List<InstanceView> list(UUID runId, int page, int size) {
    return jdbc.query(
        "SELECT i.*, t.target_state AS next_state, t.due_at AS next_due_at FROM simulation_instances i "
            + "LEFT JOIN scheduled_transitions t ON t.instance_id = i.id AND t.status = 'PENDING' "
            + "WHERE i.run_id = ? ORDER BY i.created_at DESC, i.id OFFSET ? LIMIT ?",
        VIEW_MAPPER, runId, (long) page * size, size);
  }

  public long count(UUID runId) {
    Long count = jdbc.queryForObject("SELECT count(*) FROM simulation_instances WHERE run_id = ?", Long.class, runId);
    return count == null ? 0 : count;
  }
}
