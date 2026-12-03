package dev.mockrift.simulation.state;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Per run and endpoint request counters that drive fault profiles (ADR-0009). */
@Repository
public class FaultCounterRepository {

  private final JdbcTemplate jdbc;

  public FaultCounterRepository(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  /** Atomically returns the 0-based index of this request for the run and endpoint. */
  public long next(UUID runId, String endpointRef) {
    Long n = jdbc.queryForObject(
        "INSERT INTO fault_counters (run_id, endpoint_ref, served) VALUES (?, ?, 1) "
            + "ON CONFLICT (run_id, endpoint_ref) DO UPDATE SET served = fault_counters.served + 1 "
            + "RETURNING served - 1",
        Long.class, runId, endpointRef);
    return n == null ? 0 : n;
  }
}
