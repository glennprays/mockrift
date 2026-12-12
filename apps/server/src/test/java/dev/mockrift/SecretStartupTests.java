package dev.mockrift;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
 * ADR-0012 on the v2 model: stored mock signing secrets are ciphertext bound to their mock, restarts leave them
 * untouched, and a missing or wrong master key fails startup without rewriting or regenerating anything.
 */
@Testcontainers
class SecretStartupTests {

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
  void signingSecretsAreCiphertextSurviveRestartsAndAWrongKeyFailsClosed() throws Exception {
    String secret;
    String ciphertext;
    UUID id;
    try (ConfigurableApplicationContext ctx = start("")) {
      var mocks = ctx.getBean(dev.mockrift.mocks.MockService.class);
      var created = mocks.create("Startup", null);
      id = created.mock().id();
      secret = created.signingSecret();
      JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
      ciphertext = jdbc.queryForObject("SELECT signing_secret_enc FROM mocks WHERE id = ?", String.class, id);
      assertThat(ciphertext).startsWith("v2:").doesNotContain(secret);
    }
    assertThat(dataDir.resolve("secret.key")).exists();
    String keyFile = Files.readString(dataDir.resolve("secret.key"));

    try (ConfigurableApplicationContext ctx = start("")) {
      assertThat(ctx.getBean(JdbcTemplate.class).queryForObject("SELECT signing_secret_enc FROM mocks WHERE id = ?", String.class, id))
          .as("a restart does not rewrite it").isEqualTo(ciphertext);
      assertThat(ctx.getBean(dev.mockrift.mocks.MockService.class).signingSecret(id)).contains(secret);
    }
    assertThat(Files.readString(dataDir.resolve("secret.key"))).isEqualTo(keyFile);

    String wrong = Base64.getEncoder().encodeToString(new byte[32]);
    assertThatThrownBy(() -> start(wrong).close()).hasStackTraceContaining("cannot be decrypted with the current master key");
    Files.delete(dataDir.resolve("secret.key"));
    assertThatThrownBy(() -> start("").close()).hasStackTraceContaining("refusing to generate a new key");
    assertThat(dataDir.resolve("secret.key")).doesNotExist();

    Files.writeString(dataDir.resolve("secret.key"), keyFile);
    try (ConfigurableApplicationContext ctx = start("")) {
      assertThat(ctx.getBean(JdbcTemplate.class).queryForObject("SELECT signing_secret_enc FROM mocks WHERE id = ?", String.class, id)).isEqualTo(ciphertext);
    }
  }
}
