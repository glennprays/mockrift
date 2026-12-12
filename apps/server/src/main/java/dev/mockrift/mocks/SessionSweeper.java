package dev.mockrift.mocks;

import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** Removes sessions unused for 24 hours (never `shared`), with their records, pending changes and idempotency keys. */
@Service
public class SessionSweeper {

  private final JdbcTemplate jdbc;
  private final Clock clock;
  private final Duration idle;

  public SessionSweeper(JdbcTemplate jdbc, Clock clock, @Value("${mockrift.simulation.session-idle:24h}") Duration idle) {
    this.jdbc = jdbc;
    this.clock = clock;
    this.idle = idle;
  }

  /** Deletes idle non-shared sessions; the foreign keys cascade to their data. Returns how many were removed. */
  public int sweep() {
    return jdbc.update("DELETE FROM mock_sessions WHERE session_key <> 'shared' AND last_used_at < ?",
        OffsetDateTime.now(clock).minus(idle));
  }
}
