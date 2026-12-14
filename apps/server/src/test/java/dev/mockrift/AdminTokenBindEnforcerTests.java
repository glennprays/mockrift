package dev.mockrift;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** P4-02: a non-loopback management bind requires authentication (fail closed); startup output stays clean. */
@Testcontainers
@ExtendWith(OutputCaptureExtension.class)
class AdminTokenBindEnforcerTests {

  @Container
  static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:18-alpine");

  private ConfigurableApplicationContext start(String address, String token) {
    return new SpringApplicationBuilder(MockriftApplication.class)
        .web(WebApplicationType.SERVLET)
        .run(
            "--server.port=0",
            "--server.address=" + address,
            "--mockrift.security.admin-token=" + token,
            "--spring.datasource.url=" + postgres.getJdbcUrl(),
            "--spring.datasource.username=" + postgres.getUsername(),
            "--spring.datasource.password=" + postgres.getPassword(),
            "--mockrift.mock-listener.port=0",
            "--mockrift.callbacks.worker.enabled=false",
            "--mockrift.simulation.worker.enabled=false");
  }

  @Test
  void tokenlessAllInterfacesBindFailsStartup() {
    assertThatThrownBy(() -> start("0.0.0.0", "").close())
        .hasStackTraceContaining("Set MOCKRIFT_TEAM_PASSWORD (12 to 128 characters) or MOCKRIFT_ADMIN_TOKEN");
  }

  @Test
  void tokenlessUnresolvableAddressFailsStartup() {
    assertThatThrownBy(() -> start("no-such-host.invalid", "").close())
        .isInstanceOf(Exception.class);
  }

  @Test
  void tokenizedAllInterfacesBindStartsWithoutTheUnauthenticatedWarning(CapturedOutput output) {
    ConfigurableApplicationContext ctx = start("0.0.0.0", "right-token-value");
    try {
      assertThat(ctx.isActive()).isTrue();
      assertThat(output.getAll()).doesNotContain("without authentication").contains("Auth:       admin token")
          .doesNotContain("right-token-value");
    } finally {
      ctx.close();
    }
  }

  /** The database comes from MOCKRIFT_DATABASE_URL alone; the summary names host:port/db and never the password. */
  @Test
  void mockriftDatabaseUrlConfiguresTheDatabaseAndTheSummaryHidesCredentials(CapturedOutput output) {
    URI jdbc = URI.create(postgres.getJdbcUrl().substring("jdbc:".length()));
    String password = postgres.getPassword();
    String url = "postgres://" + postgres.getUsername() + ":" + URLEncoder.encode(password, StandardCharsets.UTF_8)
        + "@" + jdbc.getHost() + ":" + jdbc.getPort() + jdbc.getPath();
    ConfigurableApplicationContext ctx = new SpringApplicationBuilder(MockriftApplication.class)
        .web(WebApplicationType.SERVLET)
        .run("--MOCKRIFT_PORT=0", "--MOCKRIFT_LISTENER_PORT=0", "--MOCKRIFT_DATABASE_URL=" + url,
            "--MOCKRIFT_CALLBACKS_WORKER_ENABLED=false", "--MOCKRIFT_SIMULATION_WORKER_ENABLED=false");
    try {
      String target = jdbc.getHost() + ":" + jdbc.getPort() + jdbc.getPath();
      assertThat(output.getAll()).contains("Mockrift ready").contains("Database:   " + target)
          .contains("Auth:       open (localhost only)").doesNotContain(":" + password + "@")
          .doesNotContain("without authentication");
    } finally {
      ctx.close();
    }
  }
}
