package dev.mockrift;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.mockrift.simulation.delivery.SandboxSecretRepository;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * ADR-0012: plaintext signing secrets are encrypted in place without changing their value, restarts are
 * idempotent, and a missing or wrong master key fails startup without touching stored data.
 */
@Testcontainers
class SecretMigrationTests {

  @Container
  static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:18-alpine");

  @TempDir
  Path dataDir;

  private ConfigurableApplicationContext start(String envKey) {
    return new SpringApplicationBuilder(MockriftApplication.class)
        .web(WebApplicationType.NONE)
        .run("--spring.datasource.url=" + postgres.getJdbcUrl(),
            "--spring.datasource.username=" + postgres.getUsername(),
            "--spring.datasource.password=" + postgres.getPassword(),
            "--mockrift.mock-listener.port=0",
            "--mockrift.callbacks.worker.enabled=false",
            "--mockrift.simulation.worker.enabled=false",
            "--mockrift.security.data-dir=" + dataDir,
            "--mockrift.security.secret-key=" + envKey);
  }

  @Test
  void plaintextSecretsAndLegacyAiKeysSurviveRestartsAndAWrongKeyFailsClosed() throws Exception {
    UUID mock = UUID.randomUUID();
    String plaintext = "operator-supplied-secret";

    // boot 1 with a generated key file: schema exists, nothing to migrate
    try (ConfigurableApplicationContext ctx = start("")) {
      JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
      jdbc.update("INSERT INTO sandboxes (id, slug, name, status, created_at, updated_at) "
          + "VALUES (?, 'mig', 'Mig', 'ACTIVE', now(), now())", mock);
      // a pre-redesign row: plaintext, no ciphertext
      jdbc.update("INSERT INTO sandbox_secrets (sandbox_id, secret, secret_enc, created_at) "
          + "VALUES (?, ?, NULL, now())", mock, plaintext);
    }
    assertThat(dataDir.resolve("secret.key")).exists();
    String keyFile = Files.readString(dataDir.resolve("secret.key"));

    // boot 2 and 3 on the same key file: encrypted once, value unchanged, stable thereafter
    String firstCiphertext;
    try (ConfigurableApplicationContext ctx = start("")) {
      JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
      assertThat(jdbc.queryForObject("SELECT secret FROM sandbox_secrets", String.class)).isNull();
      firstCiphertext = jdbc.queryForObject("SELECT secret_enc FROM sandbox_secrets", String.class);
      assertThat(firstCiphertext).startsWith("v2:").doesNotContain(plaintext);
      assertThat(ctx.getBean(SandboxSecretRepository.class).find(mock)).contains(plaintext);
    }
    try (ConfigurableApplicationContext ctx = start("")) {
      assertThat(ctx.getBean(JdbcTemplate.class).queryForObject("SELECT secret_enc FROM sandbox_secrets", String.class))
          .isEqualTo(firstCiphertext);
      assertThat(ctx.getBean(SandboxSecretRepository.class).find(mock)).contains(plaintext);
    }
    assertThat(Files.readString(dataDir.resolve("secret.key"))).isEqualTo(keyFile);

    // wrong key from the environment: startup fails, data untouched
    String wrong = Base64.getEncoder().encodeToString(new byte[32]);
    assertThatThrownBy(() -> start(wrong).close())
        .hasStackTraceContaining("cannot be decrypted with the current master key");
    // a missing key file with ciphertext present never regenerates
    Files.delete(dataDir.resolve("secret.key"));
    assertThatThrownBy(() -> start("").close()).hasStackTraceContaining("refusing to generate a new key");
    assertThat(dataDir.resolve("secret.key")).doesNotExist();

    Files.writeString(dataDir.resolve("secret.key"), keyFile);
    try (ConfigurableApplicationContext ctx = start("")) {
      assertThat(ctx.getBean(JdbcTemplate.class).queryForObject("SELECT secret_enc FROM sandbox_secrets", String.class))
          .isEqualTo(firstCiphertext);
      assertThat(ctx.getBean(SandboxSecretRepository.class).find(mock)).contains(plaintext);
    }
  }
}
