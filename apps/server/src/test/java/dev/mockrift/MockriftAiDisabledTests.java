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

/** Without MOCKRIFT_SECRET_KEY the AI settings are disabled and everything else still works (ADR-0010). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class MockriftAiDisabledTests {

  @Container
  static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:18-alpine");

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", postgres::getJdbcUrl);
    registry.add("spring.datasource.username", postgres::getUsername);
    registry.add("spring.datasource.password", postgres::getPassword);
    registry.add("mockrift.mock-listener.port", () -> 0);
    registry.add("mockrift.simulation.worker.enabled", () -> "false");
    registry.add("mockrift.callbacks.worker.enabled", () -> "false");
    registry.add("mockrift.security.secret-key", () -> "");
  }

  @Autowired Environment env;

  private final ObjectMapper mapper = new ObjectMapper();
  private final HttpClient http = HttpClient.newHttpClient();

  private HttpResponse<String> mgmt(String method, String path, String body, String... headers) throws Exception {
    HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(
            "http://127.0.0.1:" + env.getProperty("local.server.port") + path))
        .header("Content-Type", "application/json");
    for (int i = 0; i < headers.length; i += 2) {
      b.header(headers[i], headers[i + 1]);
    }
    b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
    return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
  }

  @Test
  void aiIsDisabledButManualPathWorks() throws Exception {
    assertThat(mapper.readTree(mgmt("GET", "/api/v1/ai/settings", null).body()).get("encryptionAvailable").asBoolean())
        .isFalse();

    HttpResponse<String> put = mgmt("PUT", "/api/v1/ai/settings", "{\"baseUrl\":\"http://127.0.0.1:9/v1\",\"apiKey\":\"k\"}");
    assertThat(put.statusCode()).isEqualTo(409);
    assertThat(mapper.readTree(put.body()).path("error").path("code").asText()).isEqualTo("SECRET_KEY_MISSING");

    HttpResponse<String> gen = mgmt("POST", "/api/v1/ai/drafts", "{\"prompt\":\"x\"}");
    assertThat(gen.statusCode()).isEqualTo(409);
    assertThat(mapper.readTree(gen.body()).path("error").path("code").asText()).isEqualTo("AI_NOT_CONFIGURED");

    String created = mgmt("POST", "/api/v1/sandboxes", "{\"name\":\"S\",\"slug\":\"ai-off\"}").body();
    String id = mapper.readTree(created).get("id").asText();
    mgmt("POST", "/api/v1/sandboxes/" + id + "/drafts", "{}");
    String etag = mgmt("GET", "/api/v1/sandboxes/" + id + "/revisions/1", null)
        .headers().firstValue("ETag").orElseThrow().replace("\"", "");
    String def = "{\"schemaVersion\":\"0.3\",\"name\":\"m\",\"endpoints\":[{\"method\":\"GET\",\"path\":\"/a\","
        + "\"response\":{\"status\":200,\"body\":\"ok\"}}]}";
    assertThat(mgmt("PUT", "/api/v1/sandboxes/" + id + "/drafts/1", def, "If-Match", etag).statusCode()).isEqualTo(200);
    assertThat(mgmt("POST", "/api/v1/sandboxes/" + id + "/drafts/1/publish", null).statusCode()).isEqualTo(200);
  }
}
