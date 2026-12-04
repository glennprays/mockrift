package dev.mockrift;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.WebApplicationType;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** P4-02: a non-loopback management bind requires an admin token (fail closed). */
@Testcontainers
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
        .hasStackTraceContaining("MOCKRIFT_ADMIN_TOKEN is required when server.address is not loopback");
  }

  @Test
  void tokenlessUnresolvableAddressFailsStartup() {
    assertThatThrownBy(() -> start("no-such-host.invalid", "").close())
        .isInstanceOf(Exception.class);
  }

  @Test
  void tokenizedAllInterfacesBindStarts() {
    ConfigurableApplicationContext ctx = start("0.0.0.0", "right");
    try {
      assertThat(ctx.isActive()).isTrue();
    } finally {
      ctx.close();
    }
  }
}
