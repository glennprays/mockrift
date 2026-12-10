package dev.mockrift;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Brief v2 section 8: tests address a mock by its address and a session by its key; export as Postman or OpenAPI. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class MockriftCiApiTests {

  private static final String TOKEN = "ci-api-admin-token-0123456789";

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
    registry.add("mockrift.callbacks.allowed-hosts", () -> "127.0.0.1");
  }

  @Autowired Environment env;
  @Autowired JdbcTemplate jdbc;
  @Autowired dev.mockrift.simulation.infrastructure.MockListenerConfiguration.ListenerPortHolder listener;
  @Autowired dev.mockrift.mocks.StateMachine machine;
  @Autowired dev.mockrift.mocks.Deliveries deliveries;

  private final ObjectMapper mapper = new ObjectMapper();
  private final HttpClient http = HttpClient.newHttpClient();
  private HttpServer receiver;

  @BeforeEach
  void startReceiver() throws Exception {
    receiver = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    receiver.createContext("/hook", ex -> {
      ex.getRequestBody().readAllBytes();
      ex.sendResponseHeaders(200, -1);
      ex.close();
    });
    receiver.start();
  }

  @AfterEach
  void stopReceiver() {
    receiver.stop(0);
  }

  private HttpResponse<String> mgmt(String method, String path, String body, String... headers) throws Exception {
    HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + env.getProperty("local.server.port") + path));
    if (headers.length == 0 || !headers[0].equals("no-auth")) {
      b.header("Authorization", "Bearer " + TOKEN);
    }
    if (body != null) {
      b.header("Content-Type", "application/json");
    }
    b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
    return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
  }

  private HttpResponse<String> hit(String slug, String method, String path, String body, String session) throws Exception {
    HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + listener.port() + "/s/" + slug + path))
        .header("Mockrift-Session", session).header("Content-Type", "application/json");
    b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
    return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
  }

  private JsonNode json(HttpResponse<String> r) throws Exception {
    return mapper.readTree(r.body());
  }

  private String[] template(String templateId, String name) throws Exception {
    JsonNode m = json(mgmt("POST", "/api/v1/mocks/from-template", "{\"templateId\":\"" + templateId + "\",\"name\":\"" + name + "\"}")).get("mock");
    return new String[] {m.get("id").asText(), m.get("slug").asText()};
  }

  private String base(String slug) {
    return "/api/v1/mocks/by-slug/" + slug;
  }

  @Test
  void aTestResetsItsSessionAssertsItsRecordsAndLeavesOthersAlone() throws Exception {
    String slug = template("crud-resource", "Ci data")[1];
    hit(slug, "POST", "/items", "{\"name\":\"a\"}", "run-1");
    hit(slug, "POST", "/items", "{\"name\":\"b\"}", "run-2");

    JsonNode records = json(mgmt("GET", base(slug) + "/sessions/run-1/records?resource=items", null)).get("items");
    assertThat(records).as("two seeded records and one created").hasSize(3);
    assertThat(records.toString()).contains("\"name\":\"a\"").doesNotContain("\"name\":\"b\"");

    HttpResponse<String> reset = mgmt("POST", base(slug) + "/sessions/run-1/reset", null);
    assertThat(reset.statusCode()).as(reset.body()).isEqualTo(200);
    assertThat(json(reset).get("records").asInt()).isEqualTo(3);
    assertThat(json(mgmt("GET", base(slug) + "/sessions/run-2/records?resource=items", null)).get("items").toString()).contains("\"name\":\"b\"");
    assertThat(json(mgmt("GET", base(slug) + "/sessions/run-1/records?resource=items", null)).get("items")).as("seeded again").hasSize(2);

    assertThat(mgmt("POST", base(slug) + "/sessions/shared/reset", null).statusCode()).as("shared needs confirmation").isEqualTo(409);
    assertThat(mgmt("POST", base(slug) + "/sessions/shared/reset?confirm=true", null).statusCode()).isEqualTo(200);
    assertThat(mgmt("GET", base(slug) + "/sessions/run-1/records?resource=nope", null).statusCode()).isEqualTo(404);
    assertThat(mgmt("GET", "/api/v1/mocks/by-slug/no-such-mock/sessions/x/records?resource=items", null).statusCode()).isEqualTo(404);
    assertThat(mgmt("POST", base(slug) + "/sessions/bad%20key/reset", null).statusCode()).isEqualTo(400);
  }

  @Test
  void aTestAssertsWhatTheAppCalledInOneSessionSinceAMoment() throws Exception {
    String slug = template("crud-resource", "Ci calls")[1];
    hit(slug, "GET", "/items", null, "run-a");
    String between = Instant.now().plusMillis(5).toString();
    Thread.sleep(30);
    hit(slug, "POST", "/items", "{\"name\":\"x\"}", "run-a");
    hit(slug, "GET", "/items", null, "run-b");

    JsonNode all = json(mgmt("GET", base(slug) + "/sessions/run-a/calls", null)).get("items");
    assertThat(all).hasSize(2);
    assertThat(all.get(0).get("method").asText()).as("oldest first").isEqualTo("GET");
    JsonNode since = json(mgmt("GET", base(slug) + "/sessions/run-a/calls?since=" + between, null)).get("items");
    assertThat(since).hasSize(1);
    assertThat(since.get(0).get("method").asText()).isEqualTo("POST");
    assertThat(mgmt("GET", base(slug) + "/sessions/run-a/calls?since=yesterday", null).statusCode()).isEqualTo(400);
  }

  @Test
  void aTestWaitsForAWebhookDeliveryAndGetsTheDeliveriesSeenOnTimeout() throws Exception {
    String[] m = template("payout-webhook", "Ci hooks");
    String slug = m[1];
    mgmt("PUT", "/api/v1/mocks/" + m[0], "{\"baseRevision\":" + jdbc.queryForObject("SELECT current_revision FROM mocks WHERE id = ?::uuid", Integer.class, m[0])
        + ",\"item\":{\"receivers\":[\"http://127.0.0.1:" + receiver.getAddress().getPort() + "/hook\"]}}");
    JsonNode made = json(hit(slug, "POST", "/payouts", "{\"amount\":\"5\"}", "run-w"));
    assertThat(made.get("payoutId").asText()).isNotBlank();

    HttpResponse<String> early = mgmt("GET", base(slug) + "/sessions/run-w/deliveries/wait?event=payout.paid&timeout=1s", null);
    assertThat(early.statusCode()).as("nothing is due yet").isEqualTo(408);
    assertThat(json(early).at("/error/code").asText()).isEqualTo("TIMEOUT");
    assertThat(json(early).get("seen")).isNotNull();

    jdbc.update("UPDATE mock_pending_changes SET due_at = now() - interval '1 second' WHERE mock_id = ?::uuid", m[0]);
    machine.runDue(10);
    Thread poller = new Thread(() -> {
      for (int i = 0; i < 40; i++) {
        try {
          deliveries.runOnce();
          Thread.sleep(100);
        } catch (Exception ignored) {
          return;
        }
      }
    });
    poller.start();
    HttpResponse<String> ok = mgmt("GET", base(slug) + "/sessions/run-w/deliveries/wait?event=payout.paid&timeout=20s", null);
    poller.join();
    assertThat(ok.statusCode()).as(ok.body()).isEqualTo(200);
    assertThat(json(ok).get("items").get(0).get("eventType").asText()).isEqualTo("payout.paid");
    assertThat(json(ok).get("items").get(0).get("session").asText()).isEqualTo("run-w");

    assertThat(mgmt("GET", base(slug) + "/sessions/run-other/deliveries/wait?event=payout.paid&timeout=1s", null).statusCode()).as("another session").isEqualTo(408);
    assertThat(mgmt("GET", base(slug) + "/sessions/run-w/deliveries/wait?event=payout.paid&timeout=forever", null).statusCode()).isEqualTo(400);
    assertThat(mgmt("GET", base(slug) + "/sessions/run-w/deliveries/wait?event=payout.paid&timeout=9999s", null).statusCode()).isEqualTo(400);
  }

  @Test
  void exportsAPostmanCollectionAndAnOpenApiDocumentWithoutSecretsOrIds() throws Exception {
    String[] m = template("payment-transfer", "Ci export");
    String slug = m[1];
    HttpResponse<String> postman = mgmt("GET", base(slug) + "/export?format=postman", null);
    assertThat(postman.statusCode()).isEqualTo(200);
    assertThat(postman.headers().firstValue("Content-Disposition").orElse("")).contains(slug + ".postman.json");
    JsonNode pm = json(postman);
    assertThat(pm.at("/info/schema").asText()).contains("collection/v2.1.0");
    assertThat(pm.get("variable").get(0).get("value").asText()).isEqualTo("http://127.0.0.1:" + listener.port() + "/s/" + slug);
    assertThat(pm.get("item").size()).isEqualTo(4);
    assertThat(pm.toString()).contains("{{baseUrl}}/transfers/:id").contains("\"code\":402");

    JsonNode oa = json(mgmt("GET", base(slug) + "/export?format=openapi", null));
    assertThat(oa.get("openapi").asText()).startsWith("3.");
    assertThat(oa.at("/paths/~1transfers/post/responses").has("201")).isTrue();
    assertThat(oa.at("/paths/~1transfers/post/responses").has("402")).isTrue();
    assertThat(oa.at("/paths/~1transfers~1{id}/get/parameters/0/name").asText()).isEqualTo("id");
    assertThat(oa.at("/servers/0/url").asText()).endsWith("/s/" + slug);

    for (String text : new String[] {postman.body(), oa.toString()}) {
      assertThat(text).doesNotContain("signingSecret").doesNotContain("accessKey").doesNotContain(m[0]);
    }
    assertThat(mgmt("GET", base(slug) + "/export?format=csv", null).statusCode()).isEqualTo(400);

    // what the export says can be read back by Import
    JsonNode analyzed = json(mgmt("POST", "/api/v1/import/analyze", mapper.writeValueAsString(java.util.Map.of("text", oa.toString()))));
    assertThat(analyzed.at("/analysis/format").asText()).isEqualTo("OpenAPI 3");
    assertThat(analyzed.at("/analysis/rows").toString()).contains("POST /transfers");
    JsonNode analyzedPostman = json(mgmt("POST", "/api/v1/import/analyze", mapper.writeValueAsString(java.util.Map.of("text", postman.body()))));
    assertThat(analyzedPostman.at("/analysis/format").asText()).isEqualTo("Postman collection v2.1");
  }

  @Test
  void theCiApiNeedsAuthenticationAndAnApiTokenIsNamedInActivity() throws Exception {
    String slug = template("crud-resource", "Ci auth")[1];
    assertThat(mgmt("GET", base(slug) + "/sessions/x/records?resource=items", null, "no-auth").statusCode()).as("no credentials").isEqualTo(401);
    JsonNode created = json(mgmt("POST", "/api/v1/access/tokens", "{\"name\":\"ci-main\"}"));
    String secret = created.get("secret").asText();
    HttpRequest req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + env.getProperty("local.server.port") + base(slug) + "/sessions/ci-run/reset"))
        .header("Authorization", "Bearer " + secret).POST(HttpRequest.BodyPublishers.noBody()).build();
    assertThat(http.send(req, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(200);
    var row = jdbc.queryForMap("SELECT actor_kind, actor_name FROM activity WHERE action = 'session.reset' ORDER BY id DESC LIMIT 1");
    assertThat(row.get("actor_kind")).isEqualTo("token");
    assertThat(row.get("actor_name")).isEqualTo("ci-main");
    HttpRequest wrong = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + env.getProperty("local.server.port") + base(slug) + "/sessions/ci-run/reset"))
        .header("Authorization", "Bearer nope").POST(HttpRequest.BodyPublishers.noBody()).build();
    assertThat(http.send(wrong, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(401);
  }
}
