package dev.mockrift.simulation.faults;

import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
public class FaultSwitchRepository {

  private static final String COLUMNS = "id, sandbox_id, endpoint_ref, kind, rule_kind, rule_n, status_code, delay_ms, "
      + "preset, is_on, switched_by, switched_at, auto_off_at, created_by, created_at";

  private static final RowMapper<FaultSwitch> MAPPER = (rs, i) -> new FaultSwitch(
      rs.getObject("id", UUID.class), rs.getObject("sandbox_id", UUID.class), rs.getString("endpoint_ref"),
      FaultSwitch.Kind.parse(rs.getString("kind")),
      new FaultSwitch.Rule(FaultSwitch.RuleType.parse(rs.getString("rule_kind")), rs.getInt("rule_n")),
      (Integer) rs.getObject("status_code"), (Integer) rs.getObject("delay_ms"), rs.getString("preset"),
      rs.getBoolean("is_on"), rs.getString("switched_by"), rs.getObject("switched_at", OffsetDateTime.class),
      rs.getObject("auto_off_at", OffsetDateTime.class), rs.getString("created_by"),
      rs.getObject("created_at", OffsetDateTime.class));

  private final JdbcTemplate jdbc;

  public FaultSwitchRepository(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  public void insert(FaultSwitch s) {
    jdbc.update("INSERT INTO fault_switches (" + COLUMNS + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
        s.id(), s.sandboxId(), s.endpointRef(), s.kind().wire(), s.rule().type().wire(), s.rule().n(),
        s.statusCode(), s.delayMs(), s.preset(), s.on(), s.switchedBy(), s.switchedAt(), s.autoOffAt(),
        s.createdBy(), s.createdAt());
  }

  public Optional<FaultSwitch> find(UUID id) {
    return jdbc.query("SELECT " + COLUMNS + " FROM fault_switches WHERE id = ?", MAPPER, id).stream().findFirst();
  }

  public List<FaultSwitch> forSandbox(UUID sandboxId) {
    return jdbc.query("SELECT " + COLUMNS + " FROM fault_switches WHERE sandbox_id = ? ORDER BY created_at, id",
        MAPPER, sandboxId);
  }

  public List<FaultSwitch> all() {
    return jdbc.query("SELECT " + COLUMNS + " FROM fault_switches ORDER BY created_at, id", MAPPER);
  }

  /** Switches stored as on; the automatic switch-off time is applied by the caller against the clock. */
  public List<FaultSwitch> onForSandbox(UUID sandboxId) {
    return jdbc.query("SELECT " + COLUMNS + " FROM fault_switches WHERE sandbox_id = ? AND is_on ORDER BY created_at, id",
        MAPPER, sandboxId);
  }

  /** Turning a switch on starts its counters over: "the next 5 calls" means the next 5 after now. */
  public void setOn(UUID id, boolean on, String by, OffsetDateTime at, OffsetDateTime autoOffAt) {
    jdbc.update("UPDATE fault_switches SET is_on = ?, switched_by = ?, switched_at = ?, auto_off_at = ? WHERE id = ?",
        on, by, at, on ? autoOffAt : null, id);
    if (on) {
      jdbc.update("DELETE FROM fault_switch_counters WHERE switch_id = ?", id);
    }
  }

  public int setAllOff(UUID sandboxId, String by, OffsetDateTime at) {
    return jdbc.update("UPDATE fault_switches SET is_on = FALSE, switched_by = ?, switched_at = ?, auto_off_at = NULL "
        + "WHERE sandbox_id = ? AND is_on", by, at, sandboxId);
  }

  public void delete(UUID id) {
    jdbc.update("DELETE FROM fault_switches WHERE id = ?", id);
  }

  public int deletePreset(UUID sandboxId, String preset) {
    return jdbc.update("DELETE FROM fault_switches WHERE sandbox_id = ? AND preset = ?", sandboxId, preset);
  }

  /** Atomically takes the next 0-based index of this switch for the run. */
  public long nextIndex(UUID switchId, UUID runId) {
    Long n = jdbc.queryForObject(
        "INSERT INTO fault_switch_counters (switch_id, run_id, served) VALUES (?, ?, 1) "
            + "ON CONFLICT (switch_id, run_id) DO UPDATE SET served = fault_switch_counters.served + 1 "
            + "RETURNING served - 1", Long.class, switchId, runId);
    return n == null ? 0 : n;
  }

  public void recordFired(UUID switchId, UUID runId) {
    jdbc.update("UPDATE fault_switch_counters SET fired = fired + 1 WHERE switch_id = ? AND run_id = ?", switchId, runId);
  }

  /** {served, fired} per switch for one run. */
  public Map<UUID, long[]> counters(UUID runId) {
    Map<UUID, long[]> out = new HashMap<>();
    jdbc.query("SELECT switch_id, served, fired FROM fault_switch_counters WHERE run_id = ?", rs -> {
      out.put(rs.getObject(1, UUID.class), new long[] {rs.getLong(2), rs.getLong(3)});
    }, runId);
    return out;
  }
}
