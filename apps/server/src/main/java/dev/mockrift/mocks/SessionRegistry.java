package dev.mockrift.mocks;

import dev.mockrift.shared.api.ApiException;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** Sessions of a mock: created on first use, bounded per mock, touched on every use. */
@Service
public class SessionRegistry {

  public static final String SHARED = "shared";

  private final JdbcTemplate jdbc;
  private final Clock clock;
  private final int maxPerMock;

  public SessionRegistry(JdbcTemplate jdbc, Clock clock, @Value("${mockrift.simulation.max-sessions-per-mock:500}") int maxPerMock) {
    this.jdbc = jdbc;
    this.clock = clock;
    this.maxPerMock = maxPerMock;
  }

  /** Creates the session when it is new (refused over the cap), otherwise records its use. */
  public void touch(UUID mockId, String key) {
    OffsetDateTime now = OffsetDateTime.now(clock);
    int updated = jdbc.update("UPDATE mock_sessions SET last_used_at = ? WHERE mock_id = ? AND session_key = ? "
        + "AND last_used_at < ?", now, mockId, key, now.minusSeconds(1));
    if (updated > 0) {
      return;
    }
    Integer exists = jdbc.queryForObject("SELECT count(*) FROM mock_sessions WHERE mock_id = ? AND session_key = ?",
        Integer.class, mockId, key);
    if (exists != null && exists > 0) {
      return;
    }
    Integer total = jdbc.queryForObject("SELECT count(*) FROM mock_sessions WHERE mock_id = ?", Integer.class, mockId);
    if (!SHARED.equals(key) && total != null && total >= maxPerMock) {
      throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "TOO_MANY_SESSIONS",
          "This mock already has " + maxPerMock + " sessions. Reset or wait for idle ones to expire.");
    }
    jdbc.update("INSERT INTO mock_sessions (mock_id, session_key, created_at, last_used_at) VALUES (?, ?, ?, ?) "
        + "ON CONFLICT DO NOTHING", mockId, key, now, now);
  }
}
