package dev.mockrift;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Failed sign-ins are limited per address and the block says when to retry; its own context keeps counters isolated. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class MockriftLoginRateLimitTests {

  private static final String PASSWORD = "correct horse battery";

  @Container
  static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:18-alpine");

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", postgres::getJdbcUrl);
    registry.add("spring.datasource.username", postgres::getUsername);
    registry.add("spring.datasource.password", postgres::getPassword);
    registry.add("mockrift.mock-listener.port", () -> 0);
    registry.add("mockrift.callbacks.worker.enabled", () -> "false");
    registry.add("mockrift.simulation.worker.enabled", () -> "false");
    registry.add("mockrift.security.team-password", () -> PASSWORD);
    registry.add("mockrift.security.login.max-failures-per-address", () -> 4);
  }

  @Autowired Environment env;

  private final ObjectMapper mapper = new ObjectMapper();
  private final HttpClient http = HttpClient.newHttpClient();

  private HttpResponse<String> signIn(String password) throws Exception {
    return http.send(HttpRequest.newBuilder(URI.create(
            "http://127.0.0.1:" + env.getProperty("local.server.port") + "/api/v1/session"))
        .header("Content-Type", "application/json")
        .POST(HttpRequest.BodyPublishers.ofString("{\"name\":\"X\",\"password\":\"" + password + "\"}")).build(),
        HttpResponse.BodyHandlers.ofString());
  }

  @Test
  void wrongPasswordIsRefusedThenBlockedWithRetryAfterEvenForTheRightPassword() throws Exception {
    for (int i = 0; i < 4; i++) {
      HttpResponse<String> r = signIn("wrong-password-1");
      assertThat(r.statusCode()).isEqualTo(401);
      assertThat(mapper.readTree(r.body()).path("error").path("code").asText()).isEqualTo("INVALID_CREDENTIALS");
      assertThat(r.headers().firstValue("Set-Cookie")).isEmpty();
    }
    HttpResponse<String> blocked = signIn(PASSWORD);
    assertThat(blocked.statusCode()).isEqualTo(429);
    assertThat(mapper.readTree(blocked.body()).path("error").path("code").asText()).isEqualTo("TOO_MANY_ATTEMPTS");
    assertThat(Long.parseLong(blocked.headers().firstValue("Retry-After").orElseThrow())).isPositive();
    assertThat(blocked.headers().firstValue("Set-Cookie")).isEmpty();
  }
}
