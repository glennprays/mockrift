package dev.mockrift.simulation.delivery;

import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Per-sandbox callback signing secret, generated server-side on first use.
 * Stored unencrypted in the local MVP database (ADR-0008); encryption at rest
 * belongs to the secret-storage decision D-006.
 */
@Repository
public class SandboxSecretRepository {

  private static final SecureRandom RANDOM = new SecureRandom();

  private final JdbcTemplate jdbc;

  public SandboxSecretRepository(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  /** Returns the sandbox's secret, creating it if absent; safe under concurrent callers. */
  public String getOrCreate(UUID sandboxId, OffsetDateTime now) {
    byte[] bytes = new byte[32];
    RANDOM.nextBytes(bytes);
    jdbc.update(
        "INSERT INTO sandbox_secrets (sandbox_id, secret, created_at) VALUES (?, ?, ?) "
            + "ON CONFLICT (sandbox_id) DO NOTHING",
        sandboxId, HexFormat.of().formatHex(bytes), now);
    return jdbc.queryForObject("SELECT secret FROM sandbox_secrets WHERE sandbox_id = ?", String.class, sandboxId);
  }
}
