package dev.mockrift.shared.security;

import java.nio.file.Path;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

/** Master key and password hashing beans (ADR-0011, ADR-0012). */
@Configuration
public class SecurityConfiguration {

  private static final Logger log = LoggerFactory.getLogger(SecurityConfiguration.class);

  @Bean
  SecretCipher secretCipher(JdbcTemplate jdbc, @Value("${mockrift.security.secret-key:}") String envKey,
      @Value("${mockrift.security.data-dir:./data}") String dataDir) {
    boolean ciphertextExists = Boolean.TRUE.equals(jdbc.queryForObject(
        "SELECT EXISTS (SELECT 1 FROM sandbox_secrets WHERE secret_enc IS NOT NULL) "
            + "OR EXISTS (SELECT 1 FROM ai_settings WHERE api_key_enc IS NOT NULL)", Boolean.class));
    MasterKeyStore.Resolved key = MasterKeyStore.resolve(envKey, Path.of(dataDir, "secret.key"), ciphertextExists);
    if (key.created()) {
      log.info("Generated a new master key at {}; keep this file with the database backups", key.source());
    }
    return new SecretCipher(key.key());
  }

  /** Argon2id, OWASP minimum profile (19 MiB, 2 iterations, 1 lane). */
  @Bean
  PasswordEncoder teamPasswordEncoder() {
    return new Argon2PasswordEncoder(16, 32, 1, 19_456, 2);
  }
}
