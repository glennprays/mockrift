package dev.mockrift.simulation.delivery;

import dev.mockrift.shared.security.SecretCipher;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Per-mock callback signing secret, AES-256-GCM encrypted and bound to the mock id (ADR-0008, ADR-0012). */
@Repository
public class SandboxSecretRepository {

  private final JdbcTemplate jdbc;
  private final SecretCipher cipher;

  public SandboxSecretRepository(JdbcTemplate jdbc, SecretCipher cipher) {
    this.jdbc = jdbc;
    this.cipher = cipher;
  }

  public void put(UUID sandboxId, String secret, OffsetDateTime now) {
    jdbc.update("INSERT INTO sandbox_secrets (sandbox_id, secret, secret_enc, created_at) VALUES (?, NULL, ?, ?) "
        + "ON CONFLICT (sandbox_id) DO UPDATE SET secret = NULL, secret_enc = EXCLUDED.secret_enc, "
        + "created_at = EXCLUDED.created_at", sandboxId, encrypt(sandboxId, secret), now);
  }

  public java.util.Optional<String> find(UUID sandboxId) {
    return jdbc.query("SELECT secret_enc FROM sandbox_secrets WHERE sandbox_id = ?",
        (rs, row) -> rs.getString(1), sandboxId).stream().findFirst()
        .map(stored -> cipher.decrypt(SecretCipher.Purpose.SIGNING_SECRET, sandboxId.toString(), stored));
  }

  String encrypt(UUID sandboxId, String secret) {
    return cipher.encrypt(SecretCipher.Purpose.SIGNING_SECRET, sandboxId.toString(), secret);
  }
}
