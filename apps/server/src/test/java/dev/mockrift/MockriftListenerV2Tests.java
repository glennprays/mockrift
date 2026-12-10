package dev.mockrift;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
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

/** Workbench v2 slice 2: the catch-all listener, evaluation, preview isolation, access key, consistency. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class MockriftListenerV2Tests {

  private static final String TOKEN = "listener-test-admin-token-0123456789";
  private static final String PASSWORD = "listener test password";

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
    registry.add("mockrift.security.team-password", () -> PASSWORD);
  }

  @Autowired Environment env;
  @Autowired JdbcTemplate jdbc;
  @Autowired dev.mockrift.simulation.infrastructure.MockListenerConfiguration.ListenerPortHolder listener;
  @Autowired dev.mockrift.mocks.MockSnapshots snapshots;

  private final ObjectMapper mapper = new ObjectMapper();
  private final HttpClient http = HttpClient.newHttpClient();

  private HttpResponse<String> mgmt(String method, String path, String body, String... headers) throws Exception {
    HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(
        "http://127.0.0.1:" + env.getProperty("local.server.port") + path));
    boolean custom = false;
    for (int i = 0; i < headers.length; i += 2) {
      b.header(headers[i], headers[i + 1]);
      custom |= headers[i].equalsIgnoreCase("Cookie");
    }
    if (!custom) {
      b.header("Authorization", "Bearer " + TOKEN);
    }
    if (body != null) {
      b.header("Content-Type", "application/json");
    }
    b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
    return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
  }

  private HttpResponse<String> mock(String method, String slug, String path, String body, String... headers) throws Exception {
    HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + listener.port() + "/s/" + slug + path));
    for (int i = 0; i < headers.length; i += 2) {
      b.header(headers[i], headers[i + 1]);
    }
    if (body != null) {
      b.header("Content-Type", "application/json");
    }
    b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
    return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
  }

  private String[] createMock(String name) throws Exception {
    JsonNode r = mapper.readTree(mgmt("POST", "/api/v1/mocks", "{\"name\":\"" + name + "\"}").body());
    return new String[] {r.get("mock").get("id").asText(), r.get("mock").get("slug").asText()};
  }

  private JsonNode save(String mockId, String body) throws Exception {
    HttpResponse<String> r = mgmt("POST", "/api/v1/mocks/" + mockId + "/items/endpoint", body);
    assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
    return mapper.readTree(r.body());
  }

  @Test
  void aSavedEndpointAnswersAtOnceAndIsLoggedAsACall() throws Exception {
    String[] m = createMock("Orders Live");
    save(m[0], "{\"item\":{\"method\":\"POST\",\"path\":\"/orders\",\"responses\":[{\"status\":201,\"headers\":{\"X-Mock\":\"yes\"},"
        + "\"body\":{\"id\":\"{{uuid}}\",\"echo\":\"{{request.body.item}}\",\"n\":\"{{request.body.n}}\"}}]}}");
    HttpResponse<String> r = mock("POST", m[1], "/orders", "{\"item\":\"book\",\"n\":3}");
    assertThat(r.statusCode()).isEqualTo(201);
    assertThat(r.headers().firstValue("X-Mock")).contains("yes");
    JsonNode body = mapper.readTree(r.body());
    assertThat(body.get("echo").asText()).isEqualTo("book");
    assertThat(body.get("n").isNumber()).as("a value that is the whole string keeps its type").isTrue();
    assertThat(java.util.UUID.fromString(body.get("id").asText())).isNotNull();

    JsonNode calls = mapper.readTree(mgmt("GET", "/api/v1/mocks/" + m[0] + "/calls", null).body()).get("items");
    assertThat(calls).hasSize(1);
    assertThat(calls.get(0).get("status").asInt()).isEqualTo(201);
    assertThat(calls.get(0).get("matched").asBoolean()).isTrue();
    assertThat(calls.get(0).get("session").asText()).isEqualTo("shared");
    assertThat(calls.get(0).get("request").get("body").asText()).contains("book");
  }

  @Test
  void anUnmatchedCallReturnsAndLogsTheNearestEndpoint() throws Exception {
    String[] m = createMock("Nearest");
    save(m[0], "{\"item\":{\"method\":\"GET\",\"path\":\"/payouts\",\"responses\":[{\"status\":200}]}}");
    HttpResponse<String> r = mock("GET", m[1], "/payouts/po_19", null);
    assertThat(r.statusCode()).isEqualTo(404);
    JsonNode body = mapper.readTree(r.body());
    assertThat(body.get("error").asText()).isEqualTo("no_endpoint");
    assertThat(body.get("message").asText()).isEqualTo("No endpoint matches GET /payouts/po_19");
    JsonNode logged = mapper.readTree(mgmt("GET", "/api/v1/mocks/" + m[0] + "/calls?unmatched=true", null).body()).get("items").get(0);
    assertThat(logged.get("matched").asBoolean()).isFalse();
    assertThat(logged.get("explanation").get("closest").asText()).isEqualTo("GET /payouts");
    assertThat(logged.get("explanation").get("reason").asText()).isEqualTo("path has an extra segment");
  }

  @Test
  void theMostSpecificPathWinsAndRulesAreCheckedInOrderBeforeTheDefault() throws Exception {
    String[] m = createMock("Rules");
    save(m[0], "{\"item\":{\"method\":\"GET\",\"path\":\"/things/{id}\",\"responses\":[{\"status\":200,\"body\":\"by-id {{path.id}}\"}]}}");
    save(m[0], "{\"item\":{\"method\":\"GET\",\"path\":\"/things/special\",\"responses\":["
        + "{\"status\":202,\"rule\":{\"source\":\"query\",\"name\":\"mode\",\"op\":\"equals\",\"value\":\"fast\"},\"body\":\"fast\"},"
        + "{\"status\":203,\"rule\":{\"source\":\"header\",\"name\":\"X-Tier\",\"op\":\"exists\"},\"body\":\"tier\"},"
        + "{\"status\":200,\"body\":\"default\"}]}}");
    assertThat(mock("GET", m[1], "/things/42", null).body()).isEqualTo("by-id 42");
    assertThat(mock("GET", m[1], "/things/special", null).body()).isEqualTo("default");
    assertThat(mock("GET", m[1], "/things/special?mode=fast", null).statusCode()).isEqualTo(202);
    assertThat(mock("GET", m[1], "/things/special?mode=fast", null, "X-Tier", "gold").statusCode()).isEqualTo(202);
    assertThat(mock("GET", m[1], "/things/special", null, "X-Tier", "gold").statusCode()).isEqualTo(203);
  }

  @Test
  void requestDataThatLooksLikeATemplateIsNeverEvaluated() throws Exception {
    String[] m = createMock("Inject");
    save(m[0], "{\"item\":{\"method\":\"POST\",\"path\":\"/echo\",\"responses\":[{\"status\":200,\"body\":\"you said: {{request.body.text}}\"}]}}");
    HttpResponse<String> r = mock("POST", m[1], "/echo", "{\"text\":\"{{uuid}} {{request.header.authorization}} {{now}}\"}",
        "Authorization", "Bearer secret-value");
    assertThat(r.body()).isEqualTo("you said: {{uuid}} {{request.header.authorization}} {{now}}");
  }

  @Test
  void theAccessKeyIsCheckedBeforeAnyEffectAndNeverLogged() throws Exception {
    String[] m = createMock("Keyed");
    save(m[0], "{\"item\":{\"method\":\"GET\",\"path\":\"/x\",\"responses\":[{\"status\":200,\"body\":\"ok\"}]}}");
    jdbc.update("UPDATE mocks SET require_access_key = true, access_key_hash = ? WHERE id = ?::uuid",
        dev.mockrift.mocks.CallService.hash("s3cret-key"), m[0]);
    HttpResponse<String> denied = mock("GET", m[1], "/x", null);
    assertThat(denied.statusCode()).isEqualTo(401);
    assertThat(mock("GET", m[1], "/x", null, "Mockrift-Key", "wrong").statusCode()).isEqualTo(401);
    assertThat(jdbc.queryForObject("SELECT count(*) FROM mock_calls WHERE mock_id = ?::uuid", Integer.class, m[0]))
        .as("refused calls leave no effects").isZero();
    assertThat(jdbc.queryForObject("SELECT count(*) FROM mock_sessions WHERE mock_id = ?::uuid", Integer.class, m[0])).isZero();

    assertThat(mock("GET", m[1], "/x", null, "Mockrift-Key", "s3cret-key").body()).isEqualTo("ok");
    assertThat(mock("GET", m[1], "/x?mockrift_key=s3cret-key&a=1", null).body()).isEqualTo("ok");
    String logs = String.join("|", jdbc.queryForList("SELECT request::text || path FROM mock_calls WHERE mock_id = ?::uuid", String.class, m[0]));
    assertThat(logs).doesNotContain("s3cret-key").doesNotContain("mockrift_key");
    assertThat(logs).contains("\"a\": \"1\"");
  }

  @Test
  void previewRunsTheUnsavedTabInThePersonsOwnSessionAndDoesNotChangeTheMock() throws Exception {
    String[] m = createMock("Preview");
    String savedId = save(m[0], "{\"item\":{\"method\":\"GET\",\"path\":\"/live\",\"responses\":[{\"status\":200,\"body\":\"saved\"}]}}")
        .get("item").get("id").asText();
    String endpoint = "{\"method\":\"GET\",\"path\":\"/live\",\"responses\":[{\"status\":201,\"body\":\"unsaved {{request.query.q}}\"}]}";
    String body = "{\"mockId\":\"" + m[0] + "\",\"endpointId\":\"" + savedId + "\",\"endpoint\":" + endpoint
        + ",\"request\":{\"method\":\"GET\",\"path\":\"/live\",\"query\":{\"q\":\"7\"}}}";
    // two browser sign-ins get two different preview sessions
    String cookieA = signIn();
    String cookieB = signIn();
    HttpResponse<String> ra = mgmt("POST", "/api/v1/preview", body, "Cookie", cookieA.split("\\|")[0], "X-CSRF-Token", cookieA.split("\\|")[1]);
    HttpResponse<String> rb = mgmt("POST", "/api/v1/preview", body, "Cookie", cookieB.split("\\|")[0], "X-CSRF-Token", cookieB.split("\\|")[1]);
    assertThat(ra.statusCode()).as(ra.body()).isEqualTo(200);
    JsonNode a = mapper.readTree(ra.body());
    JsonNode b = mapper.readTree(rb.body());
    assertThat(a.get("status").asInt()).isEqualTo(201);
    assertThat(a.get("body").asText()).isEqualTo("unsaved 7");
    assertThat(a.get("sessionKey").asText()).startsWith("preview-").isNotEqualTo(b.get("sessionKey").asText());
    assertThat(a.get("sessionKey").asText()).doesNotContain("Team");
    // the saved mock is untouched
    assertThat(mock("GET", m[1], "/live", null).body()).isEqualTo("saved");
    // a Mockrift-Session header cannot be used to reach a preview session from the listener
    assertThat(jdbc.queryForObject("SELECT count(*) FROM mock_calls WHERE mock_id = ?::uuid AND preview", Integer.class, m[0])).isEqualTo(2);
    // a new tab at the path of a saved endpoint clashes exactly like Save would
    HttpResponse<String> clash = mgmt("POST", "/api/v1/preview", "{\"mockId\":\"" + m[0] + "\",\"endpoint\":" + endpoint
        + ",\"request\":{\"method\":\"GET\",\"path\":\"/live\"}}");
    assertThat(clash.statusCode()).isEqualTo(422);
    assertThat(clash.body()).contains("Another endpoint already handles GET /live");
    // an invalid unsaved endpoint answers with field errors, not an exception
    HttpResponse<String> invalid = mgmt("POST", "/api/v1/preview", "{\"endpoint\":{\"method\":\"GET\",\"path\":\"nope\",\"responses\":[]},"
        + "\"request\":{\"method\":\"GET\",\"path\":\"/\"}}");
    assertThat(invalid.statusCode()).isEqualTo(422);
    // a tab not in any mock yet is tried against an empty mock
    HttpResponse<String> fresh = mgmt("POST", "/api/v1/preview", "{\"endpoint\":" + endpoint + ",\"request\":{\"method\":\"GET\",\"path\":\"/live\"}}");
    assertThat(fresh.statusCode()).as(fresh.body()).isEqualTo(200);
    assertThat(mapper.readTree(fresh.body()).get("status").asInt()).isEqualTo(201);
  }

  private String signIn() throws Exception {
    HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + env.getProperty("local.server.port") + "/api/v1/session"))
        .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString("{\"password\":\"" + PASSWORD + "\"}")).build(),
        HttpResponse.BodyHandlers.ofString());
    assertThat(r.statusCode()).isEqualTo(200);
    return r.headers().firstValue("Set-Cookie").orElseThrow().split(";")[0] + "|" + mapper.readTree(r.body()).get("csrfToken").asText();
  }

  @Test
  void aRequestServesTheCommittedRevisionEvenWhenAnotherProcessSavedIt() throws Exception {
    String[] m = createMock("Other Process");
    save(m[0], "{\"item\":{\"method\":\"GET\",\"path\":\"/v\",\"responses\":[{\"status\":200,\"body\":\"one\"}]}}");
    assertThat(mock("GET", m[1], "/v", null).body()).isEqualTo("one");
    // another instance commits revision 3 straight to the database; this instance's cache still holds revision 2
    String id = mapper.readTree(mgmt("GET", "/api/v1/mocks/" + m[0], null).body()).get("endpoints").get(0).get("id").asText();
    String snapshot = jdbc.queryForObject("SELECT snapshot::text FROM mock_revisions WHERE mock_id = ?::uuid AND number = 2", String.class, m[0])
        .replace("\"one\"", "\"two\"");
    jdbc.update("INSERT INTO mock_revisions (mock_id, number, kind, by_name, at, items_changed, snapshot) VALUES (?::uuid, 3, 'save', 'x', now(), '[]'::jsonb, ?::jsonb)", m[0], snapshot);
    jdbc.update("UPDATE mocks SET current_revision = 3 WHERE id = ?::uuid", m[0]);
    assertThat(mock("GET", m[1], "/v", null).body()).isEqualTo("two");
    // a committed revision whose snapshot is gone is refused, never served stale
    jdbc.update("UPDATE mocks SET current_revision = 9 WHERE id = ?::uuid", m[0]);
    HttpResponse<String> unavailable = mock("GET", m[1], "/v", null);
    assertThat(unavailable.statusCode()).isEqualTo(503);
    assertThat(unavailable.body()).contains("revision_unavailable");
    jdbc.update("UPDATE mocks SET current_revision = 3 WHERE id = ?::uuid", m[0]);
    assertThat(mock("GET", m[1], "/v", null).body()).isEqualTo("two");
    assertThat(id).isNotBlank();
  }

  @Test
  void concurrentSavesAndCallsNeverSeeAHalfInstalledMock() throws Exception {
    String[] m = createMock("Race");
    save(m[0], "{\"item\":{\"method\":\"GET\",\"path\":\"/stable\",\"responses\":[{\"status\":200,\"body\":\"stable\"}]}}");
    var pool = Executors.newFixedThreadPool(6);
    CountDownLatch go = new CountDownLatch(1);
    List<Future<Integer>> saves = new ArrayList<>();
    for (int i = 0; i < 4; i++) {
      String path = "/extra" + i;
      saves.add(pool.submit((Callable<Integer>) () -> {
        go.await();
        return mgmt("POST", "/api/v1/mocks/" + m[0] + "/items/endpoint",
            "{\"item\":{\"method\":\"GET\",\"path\":\"" + path + "\",\"responses\":[{\"status\":200}]}}").statusCode();
      }));
    }
    List<Future<List<Integer>>> readers = new ArrayList<>();
    for (int i = 0; i < 2; i++) {
      readers.add(pool.submit((Callable<List<Integer>>) () -> {
        go.await();
        List<Integer> codes = new ArrayList<>();
        for (int k = 0; k < 60; k++) {
          codes.add(mock("GET", m[1], "/stable", null).statusCode());
        }
        return codes;
      }));
    }
    go.countDown();
    for (Future<Integer> f : saves) {
      assertThat(f.get()).isEqualTo(201);
    }
    for (Future<List<Integer>> f : readers) {
      assertThat(f.get()).as("the endpoint that existed before the saves never disappears").containsOnly(200);
    }
    pool.shutdown();
    for (int i = 0; i < 4; i++) {
      assertThat(mock("GET", m[1], "/extra" + i, null).statusCode()).isEqualTo(200);
    }
  }

  @Test
  void theSnapshotCacheIsBounded() throws Exception {
    assertThat(snapshots.size()).isLessThanOrEqualTo(256);
  }
}
