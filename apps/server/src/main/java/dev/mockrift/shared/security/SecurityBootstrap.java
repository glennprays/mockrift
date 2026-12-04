package dev.mockrift.shared.security;

import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Startup pass over stored secrets (ADR-0012), before any worker or listener serves traffic:
 * (1) every legacy plaintext signing secret is encrypted in place, value unchanged, in one transaction;
 * (2) every ciphertext must decrypt with the resolved master key, otherwise startup fails and nothing is
 * rewritten or regenerated. Safe to run on every boot.
 */
@Component
public class SecurityBootstrap implements SmartInitializingSingleton {

  private static final Logger log = LoggerFactory.getLogger(SecurityBootstrap.class);

  private final JdbcTemplate jdbc;
  private final TransactionTemplate tx;
  private final SecretCipher cipher;

  public SecurityBootstrap(JdbcTemplate jdbc, TransactionTemplate tx, SecretCipher cipher) {
    this.jdbc = jdbc;
    this.tx = tx;
    this.cipher = cipher;
  }

  @Override
  public void afterSingletonsInstantiated() {
    verifyExistingCiphertext();
    encryptLegacySigningSecrets();
    rebindMigratedProviderKeys();
  }

  /** Providers copied from the old single configuration carry a key bound to no provider; bind it and set key_last4. */
  private void rebindMigratedProviderKeys() {
    List<Object[]> rows = jdbc.query("SELECT id, key_enc FROM ai_providers WHERE key_last4 = '????'",
        (rs, i) -> new Object[] {rs.getObject(1, UUID.class), rs.getString(2)});
    for (Object[] row : rows) {
      UUID id = (UUID) row[0];
      String key = cipher.decrypt(SecretCipher.Purpose.AI_PROVIDER_KEY, null, (String) row[1]);
      String last4 = key.length() <= 4 ? key : key.substring(key.length() - 4);
      jdbc.update("UPDATE ai_providers SET key_enc = ?, key_last4 = ? WHERE id = ?",
          cipher.encrypt(SecretCipher.Purpose.AI_PROVIDER_KEY, id.toString(), key), last4, id);
    }
    if (!rows.isEmpty()) {
      log.info("Re-encrypted {} migrated provider key(s)", rows.size());
    }
  }

  private void verifyExistingCiphertext() {
    try {
      jdbc.query("SELECT id, key_enc FROM ai_providers", rs -> {
        // a migrated row still carries the pre-V10 ciphertext (no provider id bound); it is re-encrypted just below
        String id = rs.getObject(1, UUID.class).toString();
        try {
          cipher.decrypt(SecretCipher.Purpose.AI_PROVIDER_KEY, id, rs.getString(2));
        } catch (SecretCipher.UnreadableSecretException e) {
          cipher.decrypt(SecretCipher.Purpose.AI_PROVIDER_KEY, null, rs.getString(2));
        }
      });
      jdbc.query("SELECT sandbox_id, secret_enc FROM sandbox_secrets WHERE secret_enc IS NOT NULL", rs -> {
        cipher.decrypt(SecretCipher.Purpose.SIGNING_SECRET, rs.getObject(1, UUID.class).toString(), rs.getString(2));
      });
    } catch (SecretCipher.UnreadableSecretException e) {
      throw new IllegalStateException("stored secrets cannot be decrypted with the current master key "
          + "(MOCKRIFT_SECRET_KEY or the key file in the data volume); refusing to start and leaving them untouched", e);
    }
  }

  private void encryptLegacySigningSecrets() {
    int migrated = tx.execute(status -> {
      List<Object[]> rows = jdbc.query("SELECT sandbox_id, secret FROM sandbox_secrets WHERE secret IS NOT NULL "
              + "FOR UPDATE", (rs, i) -> new Object[] {rs.getObject(1, UUID.class), rs.getString(2)});
      for (Object[] row : rows) {
        UUID id = (UUID) row[0];
        jdbc.update("UPDATE sandbox_secrets SET secret_enc = ?, secret = NULL WHERE sandbox_id = ?",
            cipher.encrypt(SecretCipher.Purpose.SIGNING_SECRET, id.toString(), (String) row[1]), id);
      }
      return rows.size();
    });
    if (migrated > 0) {
      log.info("Encrypted {} legacy signing secret(s) in place", migrated);
    }
  }
}
