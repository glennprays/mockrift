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

/**
 * P1-03 acceptance: matched + unmatched requests are logged with redacted
 * headers; >16 KB bodies carry the truncated flag; matched filter works.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class MockriftRequestLogTests {

  @Container
  static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:18-alpine");

  @DynamicPropertySource
  static void datasourceProperties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", postgres::getJdbcUrl);
    registry.add("spring.datasource.username", postgres::getUsername);
    registry.add("spring.datasource.password", postgres::getPassword);
    registry.add("mockrift.mock-listener.port", () -> 0);
    registry.add("mockrift.callbacks.worker.enabled", () -> "false");
    // Cached contexts outlive this class's container; no background DB polling.
    registry.add("mockrift.simulation.worker.enabled", () -> "false");
  }

  @Autowired
  Environment env;

  @Autowired
  org.springframework.jdbc.core.JdbcTemplate jdbc;

  @Autowired
  dev.mockrift.simulation.log.RequestLogPurge purge;

  private final ObjectMapper mapper = new ObjectMapper();
  private final HttpClient http = HttpClient.newHttpClient();

  private int mgmtPort() {
    return Integer.parseInt(env.getProperty("local.server.port"));
  }

  @Autowired
  dev.mockrift.simulation.infrastructure.MockListenerConfiguration.ListenerPortHolder listenerPortHolder;

  private int listenerPort() {
    return listenerPortHolder.port();
  }

  private HttpResponse<String> mgmt(String method, String path, String body, String... headers) throws Exception {
    HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + mgmtPort() + path))
        .header("Content-Type", "application/json");
    for (int i = 0; i < headers.length; i += 2) {
      b.header(headers[i], headers[i + 1]);
    }
    b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
    return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
  }

  private JsonNode json(String body) throws Exception {
    return mapper.readTree(body);
  }

  private String publishOneEndpoint(String slug) throws Exception {
    String id = json(mgmt("POST", "/api/v1/sandboxes", "{\"name\":\"L\",\"slug\":\"" + slug + "\"}").body())
        .get("id").asText();
    mgmt("POST", "/api/v1/sandboxes/" + id + "/drafts", "{}");
    String etag = mgmt("GET", "/api/v1/sandboxes/" + id + "/revisions/1", null)
        .headers().firstValue("ETag").orElseThrow().replace("\"", "");
    mgmt("PUT", "/api/v1/sandboxes/" + id + "/drafts/1", """
        {"schemaVersion":"0.2","name":"log","endpoints":[
          {"method":"POST","path":"/echo","response":{"status":201,"bodyJson":{"got":"x"}}}
        ]}
        """, "If-Match", etag);
    mgmt("POST", "/api/v1/sandboxes/" + id + "/drafts/1/publish", null);
    return id;
  }

  @Test
  void purgeDeletesOnlyOlderEntries() throws Exception {
    String id = publishOneEndpoint("log-purge");
    for (int i = 0; i < 2; i++) {
      HttpResponse<String> hit = http.send(HttpRequest.newBuilder(
          URI.create("http://127.0.0.1:" + listenerPort() + "/s/log-purge/echo"))
          .header("Content-Type", "application/json")
          .POST(HttpRequest.BodyPublishers.ofString("{\"n\":" + i + "}")).build(),
          HttpResponse.BodyHandlers.ofString());
      assertThat(hit.statusCode()).isEqualTo(201);
    }
    Thread.sleep(300);
    String count = "SELECT count(*) FROM mock_request_log WHERE sandbox_id = ?::uuid";
    assertThat(jdbc.queryForObject(count, Integer.class, id)).isEqualTo(2);

    Long oldId = jdbc.queryForObject(
        "SELECT min(id) FROM mock_request_log WHERE sandbox_id = ?::uuid", Long.class, id);
    jdbc.update("UPDATE mock_request_log SET occurred_at = occurred_at - interval '8 days' WHERE id = ?", oldId);

    assertThat(purge.runOnce()).isEqualTo(1);
    assertThat(jdbc.queryForObject(count, Integer.class, id)).isEqualTo(1);
    assertThat(jdbc.queryForList(
        "SELECT id FROM mock_request_log WHERE sandbox_id = ?::uuid", Long.class, id)).doesNotContain(oldId);
    assertThat(purge.runOnce()).isZero();
  }

  @Test
  void matchedAndUnmatchedLoggedWithRedaction() throws Exception {
    String id = publishOneEndpoint("log-redact");

    // matched request carrying a secret header
    HttpResponse<String> hit = http.send(HttpRequest.newBuilder(
        URI.create("http://127.0.0.1:" + listenerPort() + "/s/log-redact/echo"))
        .header("Authorization", "Bearer super-secret")
        .header("Idempotency-Key", "idem-123")
        .header("X-Keep", "visible")
        .header("Content-Type", "application/json")
        .POST(HttpRequest.BodyPublishers.ofString("{\"a\":1}")).build(),
        HttpResponse.BodyHandlers.ofString());
    assertThat(hit.statusCode()).isEqualTo(201);

    // wait for the synchronous capture to land
    Thread.sleep(300);
    HttpResponse<String> list = mgmt("GET", "/api/v1/sandboxes/" + id + "/requests", null);
    assertThat(list.statusCode()).isEqualTo(200);
    JsonNode items = json(list.body()).get("items");
    assertThat(items.size()).isGreaterThanOrEqualTo(1);

    JsonNode entry = items.get(0);
    assertThat(entry.get("matched").asBoolean()).isTrue();
    assertThat(entry.get("endpointRef").asText()).startsWith("ep-");
    assertThat(entry.get("status").asInt()).isEqualTo(201);

    JsonNode headers = entry.get("request").get("headers");
    assertThat(headers.has("Authorization")).isFalse();
    assertThat(headers.has("Idempotency-Key")).isFalse();
    assertThat(headers.get("X-Keep").asText()).isEqualTo("visible");
    assertThat(list.body()).doesNotContain("super-secret");
    assertThat(entry.toString()).doesNotContain("super-secret");
    java.util.List<String> storedRequests = jdbc.queryForList(
        "SELECT request_json FROM mock_request_log WHERE sandbox_id = ?::uuid", String.class, id);
    assertThat(storedRequests).isNotEmpty().allSatisfy(json -> assertThat(json).doesNotContain("super-secret"));

    // unmatched request
    http.send(HttpRequest.newBuilder(
        URI.create("http://127.0.0.1:" + listenerPort() + "/s/log-redact/ghost")).GET().build(),
        HttpResponse.BodyHandlers.ofString());
    Thread.sleep(300);

    HttpResponse<String> unmatchedOnly = mgmt("GET", "/api/v1/sandboxes/" + id + "/requests?matched=false", null);
    JsonNode unmatchedItems = json(unmatchedOnly.body()).get("items");
    assertThat(unmatchedItems.size()).isEqualTo(1);
    assertThat(unmatchedItems.get(0).get("matched").asBoolean()).isFalse();
    assertThat(unmatchedItems.get(0).get("endpointRef").isNull()).isTrue();
    assertThat(unmatchedItems.get(0).get("status").asInt()).isEqualTo(404);
  }

  @Test
  void oversizeBodyTruncated() throws Exception {
    String id = publishOneEndpoint("log-trunc");
    String big = "x".repeat(20 * 1024);
    http.send(HttpRequest.newBuilder(
        URI.create("http://127.0.0.1:" + listenerPort() + "/s/log-trunc/echo"))
        .POST(HttpRequest.BodyPublishers.ofString(big)).build(),
        HttpResponse.BodyHandlers.ofString());
    Thread.sleep(300);

    HttpResponse<String> list = mgmt("GET", "/api/v1/sandboxes/" + id + "/requests", null);
    JsonNode entry = json(list.body()).get("items").get(0);
    assertThat(entry.get("request").get("truncated").asBoolean()).isTrue();
    assertThat(entry.get("request").get("bodySnippet").asText().length()).isLessThanOrEqualTo(16 * 1024);
  }

  @Test
  void catchAllHitsLogAsUnmatched() throws Exception {
    String id = publishOneEndpoint("log-catchall");

    // hit a path the sandbox does not cover -> listener catch-all serves it
    HttpResponse<String> miss = http.send(HttpRequest.newBuilder(
        URI.create("http://127.0.0.1:" + listenerPort() + "/s/log-catchall/ghost")).GET().build(),
        HttpResponse.BodyHandlers.ofString());
    assertThat(miss.statusCode()).isEqualTo(404);
    assertThat(json(miss.body()).get("error").get("code").asText()).isEqualTo("NO_MATCH");

    Thread.sleep(300);
    HttpResponse<String> list = mgmt("GET", "/api/v1/sandboxes/" + id + "/requests?matched=false", null);
    assertThat(list.statusCode()).isEqualTo(200);
    JsonNode unmatched = json(list.body()).get("items");
    assertThat(unmatched.size()).isGreaterThanOrEqualTo(1);
    assertThat(unmatched.get(0).get("matched").asBoolean()).isFalse();
    assertThat(unmatched.get(0).get("url").asText()).contains("/ghost");
  }

  @Test
  void archivedSandboxHitsLogAsUnmatched() throws Exception {
    String id = publishOneEndpoint("log-archived");
    assertThat(mgmt("POST", "/api/v1/sandboxes/" + id + "/archive", null).statusCode()).isEqualTo(200);

    HttpResponse<String> after = http.send(HttpRequest.newBuilder(
        URI.create("http://127.0.0.1:" + listenerPort() + "/s/log-archived/echo"))
        .POST(HttpRequest.BodyPublishers.ofString("{}")).build(),
        HttpResponse.BodyHandlers.ofString());
    assertThat(after.statusCode()).isEqualTo(404);
    assertThat(json(after.body()).get("error").get("code").asText()).isEqualTo("NO_MATCH");

    Thread.sleep(300);
    HttpResponse<String> list = mgmt("GET", "/api/v1/sandboxes/" + id + "/requests", null);
    assertThat(list.statusCode()).isEqualTo(200);
    JsonNode items = json(list.body()).get("items");
    assertThat(items.size()).isGreaterThanOrEqualTo(1);
    assertThat(items.get(0).get("matched").asBoolean()).isFalse();
  }
}
