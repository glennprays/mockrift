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

/** MOCKRIFT_URL / MOCKRIFT_LISTENER_URL with several domains: CSRF origins, server info and exports. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class MultiDomainTests {

  private static final String PASSWORD = "multi domain password";
  private static final String TOKEN = "multi-domain-admin-token-0123";

  @Container
  static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:18-alpine");

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", postgres::getJdbcUrl);
    registry.add("spring.datasource.username", postgres::getUsername);
    registry.add("spring.datasource.password", postgres::getPassword);
    registry.add("mockrift.mock-listener.port", () -> 0);
    registry.add("MOCKRIFT_CALLBACKS_WORKER_ENABLED", () -> "false");
    registry.add("MOCKRIFT_SIMULATION_WORKER_ENABLED", () -> "false");
    registry.add("MOCKRIFT_TEAM_PASSWORD", () -> PASSWORD);
    registry.add("MOCKRIFT_ADMIN_TOKEN", () -> TOKEN);
    registry.add("MOCKRIFT_URL", () -> "https://first.example.com,https://second.example.com");
    registry.add("MOCKRIFT_LISTENER_URL", () -> "https://mocks-a.example.test,https://mocks-b.example.test");
  }

  @Autowired Environment env;

  private final ObjectMapper mapper = new ObjectMapper();
  private final HttpClient http = HttpClient.newHttpClient();

  private HttpResponse<String> call(String method, String path, String body, String... headers) throws Exception {
    HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(
        "http://127.0.0.1:" + env.getProperty("local.server.port") + path));
    if (body != null) {
      b.header("Content-Type", "application/json");
    }
    for (int i = 0; i < headers.length; i += 2) {
      b.header(headers[i], headers[i + 1]);
    }
    b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
    return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
  }

  @Test
  void cookieWritesAreAcceptedFromEveryConfiguredOriginOnly() throws Exception {
    HttpResponse<String> login = call("POST", "/api/v1/session", "{\"password\":\"" + PASSWORD + "\"}");
    assertThat(login.statusCode()).isEqualTo(200);
    String cookie = login.headers().firstValue("Set-Cookie").orElseThrow().split(";")[0];
    String csrf = mapper.readTree(login.body()).get("csrfToken").asText();

    HttpResponse<String> second = call("POST", "/api/v1/mocks", "{\"name\":\"Second\",\"slug\":\"second-origin\"}",
        "Cookie", cookie, "X-CSRF-Token", csrf, "Origin", "https://second.example.com");
    assertThat(second.statusCode()).as(second.body()).isEqualTo(201);
    HttpResponse<String> first = call("POST", "/api/v1/mocks", "{\"name\":\"First\",\"slug\":\"first-origin\"}",
        "Cookie", cookie, "X-CSRF-Token", csrf, "Origin", "https://FIRST.example.com:443");
    assertThat(first.statusCode()).as(first.body()).isEqualTo(201);

    HttpResponse<String> evil = call("POST", "/api/v1/mocks", "{\"name\":\"Evil\",\"slug\":\"evil-origin\"}",
        "Cookie", cookie, "X-CSRF-Token", csrf, "Origin", "https://evil.example.com");
    assertThat(evil.statusCode()).isEqualTo(403);
    assertThat(mapper.readTree(evil.body()).at("/error/code").asText()).isEqualTo("CSRF_REJECTED");
  }

  @Test
  void serverInfoAndExportsUseTheConfiguredListenerUrls() throws Exception {
    JsonNode info = mapper.readTree(call("GET", "/api/v1/server-info", null, "Authorization", "Bearer " + TOKEN).body());
    assertThat(info.path("listenerBaseUrl").asText()).isEqualTo("https://mocks-a.example.test");
    assertThat(info.path("listenerUrls").toString())
        .isEqualTo("[\"https://mocks-a.example.test\",\"https://mocks-b.example.test\"]");

    HttpResponse<String> created = call("POST", "/api/v1/mocks/from-template",
        "{\"templateId\":\"crud-resource\",\"name\":\"Exported\"}", "Authorization", "Bearer " + TOKEN);
    assertThat(created.statusCode()).as(created.body()).isIn(200, 201);
    String slug = mapper.readTree(created.body()).at("/mock/slug").asText();
    String base = "/api/v1/mocks/by-slug/" + slug + "/export?format=";

    JsonNode oa = mapper.readTree(call("GET", base + "openapi", null, "Authorization", "Bearer " + TOKEN).body());
    assertThat(oa.at("/servers/0/url").asText()).isEqualTo("https://mocks-a.example.test/s/" + slug);
    JsonNode pm = mapper.readTree(call("GET", base + "postman", null, "Authorization", "Bearer " + TOKEN).body());
    assertThat(pm.at("/variable/0/value").asText()).isEqualTo("https://mocks-a.example.test/s/" + slug);
  }
}
