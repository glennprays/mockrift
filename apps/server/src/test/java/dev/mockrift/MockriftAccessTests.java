package dev.mockrift;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.mockrift.simulation.infrastructure.MockListenerConfiguration.ListenerPortHolder;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.env.Environment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** P4-02 access evidence: static admin bearer token on the management API only. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@ExtendWith(OutputCaptureExtension.class)
class MockriftAccessTests {

  private static final String TOKEN = "right-token-0123456789";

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
    registry.add("mockrift.security.admin-token", () -> TOKEN);
  }

  @Autowired
  Environment env;

  @Autowired
  ListenerPortHolder listenerPortHolder;

  private final ObjectMapper mapper = new ObjectMapper();
  private final HttpClient http = HttpClient.newHttpClient();

  private HttpResponse<String> get(int port, String path, String... headers) throws Exception {
    HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).GET();
    for (int i = 0; i < headers.length; i += 2) {
      b.header(headers[i], headers[i + 1]);
    }
    return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
  }

  private HttpResponse<String> mgmt(String path, String... headers) throws Exception {
    return get(Integer.parseInt(env.getProperty("local.server.port")), path, headers);
  }

  private void assertCanonicalUnauthorized(HttpResponse<String> response) throws Exception {
    assertThat(response.statusCode()).isEqualTo(401);
    assertThat(response.headers().firstValue("Content-Type").orElse("")).startsWith("application/json");
    JsonNode error = mapper.readTree(response.body()).get("error");
    assertThat(error.get("code").asText()).isEqualTo("UNAUTHORIZED");
    assertThat(error.get("message").asText()).isEqualTo("a valid admin token is required");
    assertThat(error.get("requestId").asText()).isNotBlank();
    assertThat(error.get("details").isArray()).isTrue();
    assertThat(response.body()).doesNotContain(TOKEN);
  }

  @Test
  void missingAndWrongTokensAreRejected() throws Exception {
    assertCanonicalUnauthorized(mgmt("/api/v1/sandboxes"));
    assertCanonicalUnauthorized(mgmt("/api/v1/sandboxes", "Authorization", "Bearer wrong"));
    assertCanonicalUnauthorized(mgmt("/api/v1/sandboxes", "Authorization", "Bearer"));
    assertCanonicalUnauthorized(mgmt("/api/v1/sandboxes", "Authorization", "Basic " + TOKEN));
    assertCanonicalUnauthorized(mgmt("/api/v1/sandboxes", "Authorization", TOKEN));
    assertCanonicalUnauthorized(mgmt("/api/v1/sandboxes?token=" + TOKEN));
  }

  @Test
  void correctBearerIsAccepted(CapturedOutput output) throws Exception {
    assertThat(mgmt("/api/v1/sandboxes", "Authorization", "Bearer " + TOKEN).statusCode()).isEqualTo(200);
    assertThat(mgmt("/api/v1/sandboxes", "Authorization", "bearer " + TOKEN).statusCode()).isEqualTo(200);
    assertThat(output.getAll()).doesNotContain(TOKEN);
  }

  @Test
  void healthStaysPublicButInfoIsGated() throws Exception {
    assertThat(mgmt("/api/v1/health").statusCode()).isEqualTo(200);
    assertThat(mgmt("/actuator/health").statusCode()).isEqualTo(200);
    assertCanonicalUnauthorized(mgmt("/actuator/info"));
    assertThat(mgmt("/actuator/info", "Authorization", "Bearer " + TOKEN).statusCode()).isEqualTo(200);
  }

  @Test
  void mockListenerIsUnaffectedAndAdminApiStaysRejected() throws Exception {
    int port = listenerPortHolder.port();
    assertThat(get(port, "/s/__health").statusCode()).isEqualTo(200);
    assertThat(get(port, "/s/unknown").statusCode()).isEqualTo(404);
    assertThat(get(port, "/__admin/mappings").statusCode()).isEqualTo(401);
    assertThat(get(port, "/__admin/mappings", "Authorization", "Bearer " + TOKEN).statusCode()).isEqualTo(401);
  }
}
