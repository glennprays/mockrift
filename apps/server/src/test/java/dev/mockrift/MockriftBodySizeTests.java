package dev.mockrift;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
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

/** Request body caps on the management API (200 bytes here) and the mock listener (100 bytes here). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class MockriftBodySizeTests {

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
    registry.add("mockrift.security.max-body-bytes", () -> "200");
    registry.add("mockrift.security.listener-max-body-bytes", () -> "100");
  }

  @Autowired Environment env;
  @Autowired dev.mockrift.simulation.infrastructure.MockListenerConfiguration.ListenerPortHolder listenerPortHolder;

  private final ObjectMapper mapper = new ObjectMapper();
  private final HttpClient http = HttpClient.newHttpClient();

  private HttpResponse<String> mgmt(String method, String path, HttpRequest.BodyPublisher body, String... headers)
      throws Exception {
    HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(
        "http://127.0.0.1:" + env.getProperty("local.server.port") + path)).header("Content-Type", "application/json");
    for (int i = 0; i < headers.length; i += 2) {
      b.header(headers[i], headers[i + 1]);
    }
    b.method(method, body);
    return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
  }

  private HttpResponse<String> mgmt(String method, String path, String body, String... headers) throws Exception {
    return mgmt(method, path, body == null ? HttpRequest.BodyPublishers.noBody()
        : HttpRequest.BodyPublishers.ofString(body), headers);
  }

  private void assertTooLarge(HttpResponse<String> r) throws Exception {
    assertThat(r.statusCode()).as(r.body()).isEqualTo(413);
    assertThat(r.headers().firstValue("Content-Type").orElse("")).contains("application/json");
    JsonNode error = mapper.readTree(r.body()).get("error");
    assertThat(error.get("code").asText()).isEqualTo("PAYLOAD_TOO_LARGE");
    assertThat(error.get("requestId").asText()).isNotBlank();
  }

  @Test
  void managementBodyOverCapWithContentLengthGets413() throws Exception {
    assertTooLarge(mgmt("POST", "/api/v1/sandboxes", "{\"name\":\"" + "n".repeat(300) + "\",\"slug\":\"big\"}"));
  }

  @Test
  void managementChunkedBodyOverCapGets413FromTheCountingStream() throws Exception {
    String body = "{\"name\":\"" + "n".repeat(300) + "\",\"slug\":\"big-chunked\"}";
    HttpRequest.BodyPublisher chunked = HttpRequest.BodyPublishers.fromPublisher(
        HttpRequest.BodyPublishers.ofString(body));
    assertThat(chunked.contentLength()).isNegative();
    assertTooLarge(mgmt("POST", "/api/v1/sandboxes", chunked));
  }

  @Test
  void managementBodyUnderCapAndBodylessRequestsPass() throws Exception {
    HttpResponse<String> created = mgmt("POST", "/api/v1/sandboxes", "{\"name\":\"S\",\"slug\":\"body-ok\"}");
    assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
    assertThat(mgmt("GET", "/api/v1/sandboxes", (String) null).statusCode()).isEqualTo(200);
    assertThat(mgmt("GET", "/api/v1/health", (String) null).statusCode()).isEqualTo(200);
  }

  @Test
  void listenerRejectsDeclaredBodyOverCapAndServesSmallOnes() throws Exception {
    String id = mapper.readTree(mgmt("POST", "/api/v1/sandboxes", "{\"name\":\"L\",\"slug\":\"body-listener\"}").body())
        .get("id").asText();
    mgmt("POST", "/api/v1/sandboxes/" + id + "/drafts", "{}");
    String etag = mgmt("GET", "/api/v1/sandboxes/" + id + "/revisions/1", (String) null)
        .headers().firstValue("ETag").orElseThrow().replace("\"", "");
    String def = "{\"schemaVersion\":\"0.3\",\"name\":\"b\",\"endpoints\":[{\"method\":\"POST\",\"path\":\"/echo\","
        + "\"response\":{\"status\":201}}]}";
    assertThat(def.length()).isLessThan(200);
    assertThat(mgmt("PUT", "/api/v1/sandboxes/" + id + "/drafts/1", def, "If-Match", etag).statusCode()).isEqualTo(200);
    assertThat(mgmt("POST", "/api/v1/sandboxes/" + id + "/drafts/1/publish", (String) null).statusCode()).isEqualTo(200);

    String url = "http://127.0.0.1:" + listenerPortHolder.port() + "/s/body-listener/echo";
    HttpResponse<String> small = http.send(HttpRequest.newBuilder(URI.create(url))
        .POST(HttpRequest.BodyPublishers.ofString("{\"a\":1}")).build(), HttpResponse.BodyHandlers.ofString());
    assertThat(small.statusCode()).isEqualTo(201);

    HttpResponse<String> big = http.send(HttpRequest.newBuilder(URI.create(url))
        .POST(HttpRequest.BodyPublishers.ofString("x".repeat(500))).build(), HttpResponse.BodyHandlers.ofString());
    assertTooLarge(big);
  }
}
