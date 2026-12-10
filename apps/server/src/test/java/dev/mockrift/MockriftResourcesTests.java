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

/** Workbench v2 slice 3: resources, sessions, idempotency, state changes, callbacks. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class MockriftResourcesTests {

  private static final String TOKEN = "resources-test-admin-token-0123456789";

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
    registry.add("mockrift.callbacks.allowed-hosts", () -> "127.0.0.1,receiver.test");
  }

  @Autowired Environment env;
  @Autowired JdbcTemplate jdbc;
  @Autowired dev.mockrift.simulation.infrastructure.MockListenerConfiguration.ListenerPortHolder listener;
  @Autowired dev.mockrift.mocks.StateMachine machine;
  @Autowired dev.mockrift.mocks.SessionSweeper sweeper;

  private final ObjectMapper mapper = new ObjectMapper();
  private final HttpClient http = HttpClient.newHttpClient();

  private HttpResponse<String> mgmt(String method, String path, String body) throws Exception {
    HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + env.getProperty("local.server.port") + path))
        .header("Authorization", "Bearer " + TOKEN);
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

  private JsonNode post(String mockId, String kind, String item) throws Exception {
    HttpResponse<String> r = mgmt("POST", "/api/v1/mocks/" + mockId + "/items/" + kind, "{\"item\":" + item + "}");
    assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
    return mapper.readTree(r.body()).get("item");
  }

  /** A transfers resource with CRUD-style endpoints, as the UI creates it. */
  private record Transfers(String mockId, String slug, String resourceId, String createId, String readId) {}

  private Transfers transfers(String name, String states, String initial, String changes, String records) throws Exception {
    String[] m = createMock(name);
    JsonNode res = post(m[0], "resource", "{\"name\":\"transfers\",\"states\":" + states + ",\"initialState\":" + initial
        + ",\"stateChanges\":" + changes + ",\"initialRecords\":" + records + "}");
    String rid = res.get("id").asText();
    JsonNode create = post(m[0], "endpoint", "{\"method\":\"POST\",\"path\":\"/transfers\",\"data\":{\"action\":\"create\",\"resourceId\":\"" + rid
        + "\",\"callbackFrom\":\"header\"},\"responses\":[{\"status\":202,\"body\":\"{{record}}\"}],"
        + "\"idempotency\":{\"mode\":\"optional\",\"header\":\"Idempotency-Key\"}}");
    JsonNode read = post(m[0], "endpoint", "{\"method\":\"GET\",\"path\":\"/transfers/{id}\",\"data\":{\"action\":\"read\",\"resourceId\":\"" + rid
        + "\"},\"responses\":[{\"status\":200,\"body\":\"{{record}}\"}]}");
    post(m[0], "endpoint", "{\"method\":\"GET\",\"path\":\"/transfers\",\"data\":{\"action\":\"read\",\"resourceId\":\"" + rid
        + "\"},\"responses\":[{\"status\":200,\"body\":{\"data\":\"{{records}}\"}}]}");
    return new Transfers(m[0], m[1], rid, create.get("id").asText(), read.get("id").asText());
  }

  @Test
  void sessionsIsolateRecordsAndResetOnlyClearsTheirOwn() throws Exception {
    Transfers t = transfers("Isolation", "[\"PROCESSING\",\"SUCCESS\"]", "\"PROCESSING\"", "[]", "[{\"id\":\"seed1\",\"amount\":1}]");
    JsonNode a = mapper.readTree(mock("POST", t.slug(), "/transfers", "{\"amount\":50}", "Mockrift-Session", "run-a").body());
    mock("POST", t.slug(), "/transfers", "{\"amount\":60}", "Mockrift-Session", "run-a");
    mock("POST", t.slug(), "/transfers", "{\"amount\":70}", "Mockrift-Session", "run-b");

    // server-generated id, initial state, request fields stored
    assertThat(a.get("id").asText()).startsWith("rec_");
    assertThat(a.get("state").asText()).isEqualTo("PROCESSING");
    assertThat(a.get("amount").asInt()).isEqualTo(50);

    JsonNode listA = mapper.readTree(mock("GET", t.slug(), "/transfers", null, "Mockrift-Session", "run-a").body()).get("data");
    JsonNode listB = mapper.readTree(mock("GET", t.slug(), "/transfers", null, "Mockrift-Session", "run-b").body()).get("data");
    // each session starts from the initial data (seeded lazily) plus what it created
    assertThat(listA).hasSize(3);
    assertThat(listB).hasSize(2);
    assertThat(mock("GET", t.slug(), "/transfers/" + a.get("id").asText(), null, "Mockrift-Session", "run-b").statusCode()).isEqualTo(404);
    assertThat(mock("GET", t.slug(), "/transfers/" + a.get("id").asText(), null, "Mockrift-Session", "run-a").statusCode()).isEqualTo(200);

    HttpResponse<String> reset = mgmt("POST", "/api/v1/mocks/" + t.mockId() + "/sessions/run-a/reset", null);
    assertThat(reset.statusCode()).isEqualTo(200);
    assertThat(mock("GET", t.slug(), "/transfers/" + a.get("id").asText(), null, "Mockrift-Session", "run-a").statusCode()).isEqualTo(404);
    // reset re-seeds from initial data on next use; the other session is intact
    assertThat(mapper.readTree(mock("GET", t.slug(), "/transfers", null, "Mockrift-Session", "run-a").body()).get("data")).hasSize(1);
    assertThat(mapper.readTree(mock("GET", t.slug(), "/transfers", null, "Mockrift-Session", "run-b").body()).get("data")).hasSize(2);
    assertThat(jdbc.queryForObject("SELECT count(*) FROM activity WHERE action = 'session.reset' AND sandbox_id = ?::uuid", Integer.class, t.mockId())).isEqualTo(1);
  }

  @Test
  void resettingSharedAsksForConfirmationFirst() throws Exception {
    Transfers t = transfers("Shared reset", "[]", "null", "[]", "[]");
    mock("POST", t.slug(), "/transfers", "{\"amount\":1}");
    HttpResponse<String> asked = mgmt("POST", "/api/v1/mocks/" + t.mockId() + "/sessions/shared/reset", null);
    assertThat(asked.statusCode()).isEqualTo(409);
    assertThat(mapper.readTree(asked.body()).get("error").get("code").asText()).isEqualTo("CONFIRM_REQUIRED");
    assertThat(asked.body()).contains("1 record");
    assertThat(jdbc.queryForObject("SELECT count(*) FROM mock_records WHERE mock_id = ?::uuid", Integer.class, t.mockId())).isEqualTo(1);
    assertThat(mgmt("POST", "/api/v1/mocks/" + t.mockId() + "/sessions/shared/reset", "{\"confirm\":true}").statusCode()).isEqualTo(200);
    assertThat(jdbc.queryForObject("SELECT count(*) FROM mock_records WHERE mock_id = ?::uuid", Integer.class, t.mockId())).isZero();
  }

  @Test
  void aSameKeySameBodyReplaysAndADifferentBodyConflictsEvenUnderConcurrency() throws Exception {
    Transfers t = transfers("Idem", "[]", "null", "[]", "[]");
    HttpResponse<String> first = mock("POST", t.slug(), "/transfers", "{\"amount\":5}", "Idempotency-Key", "k1");
    HttpResponse<String> replay = mock("POST", t.slug(), "/transfers", "{\"amount\":5}", "Idempotency-Key", "k1");
    assertThat(first.statusCode()).isEqualTo(202);
    assertThat(first.headers().firstValue("Idempotent-Replayed")).isEmpty();
    assertThat(replay.headers().firstValue("Idempotent-Replayed")).contains("true");
    assertThat(replay.body()).isEqualTo(first.body());
    HttpResponse<String> other = mock("POST", t.slug(), "/transfers", "{\"amount\":6}", "Idempotency-Key", "k1");
    assertThat(other.statusCode()).isEqualTo(409);
    assertThat(jdbc.queryForObject("SELECT count(*) FROM mock_records WHERE mock_id = ?::uuid", Integer.class, t.mockId())).isEqualTo(1);
    // the key is stored as a hash only
    assertThat(jdbc.queryForObject("SELECT count(*) FROM mock_idempotency WHERE key_hash = 'k1'", Integer.class)).isZero();

    // eight concurrent calls with one new key create exactly one record
    var pool = Executors.newFixedThreadPool(8);
    CountDownLatch go = new CountDownLatch(1);
    List<Future<HttpResponse<String>>> calls = new ArrayList<>();
    for (int i = 0; i < 8; i++) {
      calls.add(pool.submit((Callable<HttpResponse<String>>) () -> {
        go.await();
        return mock("POST", t.slug(), "/transfers", "{\"amount\":9}", "Idempotency-Key", "race");
      }));
    }
    go.countDown();
    List<String> bodies = new ArrayList<>();
    for (Future<HttpResponse<String>> f : calls) {
      bodies.add(f.get().body());
    }
    pool.shutdown();
    assertThat(bodies).containsOnly(bodies.get(0));
    assertThat(jdbc.queryForObject("SELECT count(*) FROM mock_records WHERE mock_id = ?::uuid AND data->>'amount' = '9'", Integer.class, t.mockId())).isEqualTo(1);
  }

  @Test
  void aConfiguredConflictResponseIsUsedAndRequiredKeysAreEnforced() throws Exception {
    String[] m = createMock("Idem conf");
    post(m[0], "endpoint", "{\"method\":\"POST\",\"path\":\"/pay\",\"responses\":[{\"status\":201,\"body\":\"ok\"}],\"idempotency\":"
        + "{\"mode\":\"required\",\"header\":\"X-Idem\",\"conflictStatus\":422,\"conflictBody\":{\"error\":\"reused\"}}}");
    assertThat(mock("POST", m[1], "/pay", "{}").statusCode()).isEqualTo(400);
    assertThat(mock("POST", m[1], "/pay", "{\"a\":1}", "X-Idem", "z").statusCode()).isEqualTo(201);
    HttpResponse<String> conflict = mock("POST", m[1], "/pay", "{\"a\":2}", "X-Idem", "z");
    assertThat(conflict.statusCode()).isEqualTo(422);
    assertThat(conflict.body()).isEqualTo("{\"error\":\"reused\"}");
  }

  @Test
  void stateChangesAreDueAfterTheirTimeEmitAnEventAndNeverDoubleApplyAcrossWorkers() throws Exception {
    Transfers t = transfers("States", "[\"PROCESSING\",\"SUCCESS\"]", "\"PROCESSING\"",
        "[{\"from\":\"PROCESSING\",\"to\":\"SUCCESS\",\"trigger\":{\"type\":\"after\",\"afterMs\":10000},\"emits\":\"transfer.completed\"}]", "[]");
    String id = mapper.readTree(mock("POST", t.slug(), "/transfers", "{\"amount\":3}").body()).get("id").asText();
    assertThat(jdbc.queryForObject("SELECT count(*) FROM mock_pending_changes WHERE mock_id = ?::uuid AND status = 'PENDING'", Integer.class, t.mockId())).isEqualTo(1);
    assertThat(machine.runDue(100)).as("nothing is due yet").isZero();
    assertThat(mapper.readTree(mock("GET", t.slug(), "/transfers/" + id, null).body()).get("state").asText()).isEqualTo("PROCESSING");

    jdbc.update("UPDATE mock_pending_changes SET due_at = now() - interval '1 second' WHERE mock_id = ?::uuid", t.mockId());
    var pool = Executors.newFixedThreadPool(6);
    CountDownLatch go = new CountDownLatch(1);
    List<Future<Integer>> claims = new ArrayList<>();
    for (int i = 0; i < 6; i++) {
      claims.add(pool.submit((Callable<Integer>) () -> {
        go.await();
        return machine.runDue(100);
      }));
    }
    go.countDown();
    int claimed = 0;
    for (Future<Integer> f : claims) {
      claimed += f.get();
    }
    pool.shutdown();
    assertThat(claimed).as("exactly one worker applies it").isEqualTo(1);
    assertThat(mapper.readTree(mock("GET", t.slug(), "/transfers/" + id, null).body()).get("state").asText()).isEqualTo("SUCCESS");
    assertThat(jdbc.queryForObject("SELECT count(*) FROM mock_events WHERE mock_id = ?::uuid AND event_type = 'transfer.completed'", Integer.class, t.mockId())).isEqualTo(1);
    String payload = jdbc.queryForObject("SELECT payload::text FROM mock_events WHERE mock_id = ?::uuid", String.class, t.mockId());
    assertThat(payload).contains("\"state\": \"SUCCESS\"").contains(id);
  }

  @Test
  void aChangeIsSkippedWhenTheRecordLeftItsState() throws Exception {
    Transfers t = transfers("Skip", "[\"PROCESSING\",\"CANCELLED\",\"SUCCESS\"]", "\"PROCESSING\"",
        "[{\"from\":\"PROCESSING\",\"to\":\"SUCCESS\",\"trigger\":{\"type\":\"after\",\"afterMs\":0},\"emits\":null}]", "[]");
    String id = mapper.readTree(mock("POST", t.slug(), "/transfers", "{}").body()).get("id").asText();
    jdbc.update("UPDATE mock_records SET state = 'CANCELLED' WHERE mock_id = ?::uuid AND record_id = ?", t.mockId(), id);
    assertThat(machine.runDue(100)).isEqualTo(1);
    assertThat(jdbc.queryForObject("SELECT state FROM mock_records WHERE mock_id = ?::uuid AND record_id = ?", String.class, t.mockId(), id)).isEqualTo("CANCELLED");
    assertThat(jdbc.queryForObject("SELECT status FROM mock_pending_changes WHERE mock_id = ?::uuid", String.class, t.mockId())).isEqualTo("SKIPPED");
  }

  @Test
  void aCallbackUrlIsCheckedAgainstTheHostPolicyAndKeptWithTheRecord() throws Exception {
    Transfers t = transfers("Callbacks", "[]", "null", "[]", "[]");
    HttpResponse<String> blocked = mock("POST", t.slug(), "/transfers", "{}", "Mockrift-Callback-Url", "http://evil.example/hook");
    assertThat(blocked.statusCode()).isEqualTo(400);
    assertThat(blocked.body()).contains("callback_host_not_allowed").contains("evil.example");
    assertThat(mock("POST", t.slug(), "/transfers", "{}", "Mockrift-Callback-Url", "http://169.254.169.254/latest").statusCode()).isEqualTo(400);
    assertThat(mock("POST", t.slug(), "/transfers", "{}", "Mockrift-Callback-Url", "http://user:pw@receiver.test/x").statusCode()).isEqualTo(400);
    assertThat(jdbc.queryForObject("SELECT count(*) FROM mock_records WHERE mock_id = ?::uuid", Integer.class, t.mockId())).as("refused creates leave nothing").isZero();
    HttpResponse<String> ok = mock("POST", t.slug(), "/transfers", "{}", "Mockrift-Callback-Url", "https://receiver.test/hook");
    assertThat(ok.statusCode()).isEqualTo(202);
    assertThat(jdbc.queryForObject("SELECT callback_url FROM mock_records WHERE mock_id = ?::uuid", String.class, t.mockId())).isEqualTo("https://receiver.test/hook");
  }

  @Test
  void idleSessionsGoAfterADayButSharedAndRecentOnesStay() throws Exception {
    Transfers t = transfers("Sweep", "[]", "null", "[]", "[]");
    mock("POST", t.slug(), "/transfers", "{}", "Mockrift-Session", "old");
    mock("POST", t.slug(), "/transfers", "{}", "Mockrift-Session", "new");
    mock("POST", t.slug(), "/transfers", "{}");
    jdbc.update("UPDATE mock_sessions SET last_used_at = now() - interval '25 hours' WHERE mock_id = ?::uuid AND session_key IN ('old', 'shared')", t.mockId());
    assertThat(sweeper.sweep()).isEqualTo(1);
    assertThat(jdbc.queryForList("SELECT session_key FROM mock_sessions WHERE mock_id = ?::uuid ORDER BY 1", String.class, t.mockId())).containsExactly("new", "shared");
    assertThat(jdbc.queryForObject("SELECT count(*) FROM mock_records WHERE mock_id = ?::uuid AND session_key = 'old'", Integer.class, t.mockId())).isZero();
  }

  @Test
  void crudEndpointsAreProposedAndCreatedTogetherAsOneRevision() throws Exception {
    String[] m = createMock("Crud");
    JsonNode res = post(m[0], "resource", "{\"name\":\"orders\"}");
    String rid = res.get("id").asText();
    JsonNode proposed = mapper.readTree(mgmt("GET", "/api/v1/mocks/" + m[0] + "/resources/" + rid + "/crud-endpoints", null).body()).get("items");
    assertThat(proposed).hasSize(5);
    assertThat(proposed.get(0).get("item").get("path").asText()).isEqualTo("/orders");
    StringBuilder items = new StringBuilder();
    for (JsonNode p : proposed) {
      if (items.length() > 0) {
        items.append(',');
      }
      items.append("{\"kind\":\"endpoint\",\"item\":").append(p.get("item")).append('}');
    }
    HttpResponse<String> r = mgmt("POST", "/api/v1/mocks/" + m[0] + "/items", "{\"items\":[" + items + "]}");
    assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
    assertThat(jdbc.queryForObject("SELECT current_revision FROM mocks WHERE id = ?::uuid", Integer.class, m[0])).isEqualTo(3);
    JsonNode again = mapper.readTree(mgmt("GET", "/api/v1/mocks/" + m[0] + "/resources/" + rid + "/crud-endpoints", null).body()).get("items");
    again.forEach(p -> assertThat(p.get("exists").asBoolean()).isTrue());
    // the generated endpoints work end to end
    JsonNode created = mapper.readTree(mock("POST", m[1], "/orders", "{\"sku\":\"x\"}").body());
    assertThat(created.get("sku").asText()).isEqualTo("x");
    assertThat(mock("GET", m[1], "/orders/" + created.get("id").asText(), null).statusCode()).isEqualTo(200);
    assertThat(mock("PATCH", m[1], "/orders/" + created.get("id").asText(), "{\"sku\":\"y\"}").body()).contains("\"sku\":\"y\"");
    assertThat(mock("DELETE", m[1], "/orders/" + created.get("id").asText(), null).statusCode()).isEqualTo(200);
    assertThat(mock("GET", m[1], "/orders/" + created.get("id").asText(), null).statusCode()).isEqualTo(404);
  }
}
