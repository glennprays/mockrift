package dev.mockrift.simulation.delivery;

import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Per-sandbox callback signing secret supplied by the operator.
 * Stored unencrypted in the local MVP database (ADR-0008).
 */
@Repository
public class SandboxSecretRepository {

  private final JdbcTemplate jdbc;

  public SandboxSecretRepository(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  public void put(UUID sandboxId, String secret, OffsetDateTime now) {
    jdbc.update("INSERT INTO sandbox_secrets (sandbox_id, secret, created_at) VALUES (?, ?, ?) "
        + "ON CONFLICT (sandbox_id) DO UPDATE SET secret = EXCLUDED.secret, created_at = EXCLUDED.created_at",
        sandboxId, secret, now);
  }

  public java.util.Optional<String> find(UUID sandboxId) {
    return jdbc.query("SELECT secret FROM sandbox_secrets WHERE sandbox_id = ?",
        (rs, row) -> rs.getString(1), sandboxId).stream().findFirst();
  }
}
