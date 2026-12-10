package dev.mockrift;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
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

/** Workbench v2 slice 4: scenarios per call and for everyone, patterns, expiry, SSE. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class MockriftScenarioTests {

  private static final String TOKEN = "scenario-test-admin-token-0123456789";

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
    registry.add("mockrift.events.max-subscribers", () -> "2");
  }

  @Autowired Environment env;
  @Autowired JdbcTemplate jdbc;
  @Autowired dev.mockrift.simulation.infrastructure.MockListenerConfiguration.ListenerPortHolder listener;
  @Autowired dev.mockrift.mocks.Activations activations;
  @Autowired dev.mockrift.mocks.StateMachine machine;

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

  private HttpResponse<String> call(String method, String slug, String path, String body, String... headers) throws Exception {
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

  /** POST /transfers with a default 201 and a 402 insufficient-balance response. */
  private record Setup(String mockId, String slug, String endpointId, String okId, String insufficientId) {}

  private Setup setup(String name) throws Exception {
    String[] m = createMock(name);
    JsonNode ep = post(m[0], "endpoint", "{\"method\":\"POST\",\"path\":\"/transfers\",\"responses\":["
        + "{\"status\":201,\"body\":\"created\"},"
        + "{\"status\":402,\"body\":\"insufficient\",\"rule\":{\"source\":\"header\",\"name\":\"X-Never\",\"op\":\"exists\"}}]}");
    return new Setup(m[0], m[1], ep.get("id").asText(), ep.get("responses").get(0).get("id").asText(), ep.get("responses").get(1).get("id").asText());
  }

  private String scenario(Setup s, String name, String effects) throws Exception {
    return post(s.mockId(), "scenario", "{\"name\":\"" + name + "\",\"effects\":" + effects + "}").get("id").asText();
  }

  private String eff(String kind, String targetKey, String targetId, String params, String pattern) {
    return "{\"kind\":\"" + kind + "\",\"target\":{\"" + targetKey + "\":\"" + targetId + "\"},\"params\":" + params + ",\"pattern\":" + pattern + "}";
  }

  @Test
  void aHeaderScenarioGetsItsResponseWhileAnUnmodifiedCallAtTheSameTimeGets201() throws Exception {
    Setup s = setup("Header");
    scenario(s, "Insufficient balance", "[" + eff("use_response", "endpointId", s.endpointId(), "{\"responseId\":\"" + s.insufficientId() + "\"}", "{\"type\":\"always\"}") + "]");
    var pool = Executors.newFixedThreadPool(4);
    CountDownLatch go = new CountDownLatch(1);
    List<Future<HttpResponse<String>>> with = new ArrayList<>();
    List<Future<HttpResponse<String>>> without = new ArrayList<>();
    for (int i = 0; i < 4; i++) {
      with.add(pool.submit((Callable<HttpResponse<String>>) () -> {
        go.await();
        return call("POST", s.slug(), "/transfers", "{}", "Mockrift-Scenario", "insufficient-balance");
      }));
      without.add(pool.submit((Callable<HttpResponse<String>>) () -> {
        go.await();
        return call("POST", s.slug(), "/transfers", "{}");
      }));
    }
    go.countDown();
    for (Future<HttpResponse<String>> f : with) {
      HttpResponse<String> r = f.get();
      assertThat(r.statusCode()).isEqualTo(402);
      assertThat(r.headers().firstValue("Mockrift-Scenario-Applied")).contains("insufficient-balance");
    }
    for (Future<HttpResponse<String>> f : without) {
      HttpResponse<String> r = f.get();
      assertThat(r.statusCode()).isEqualTo(201);
      assertThat(r.headers().firstValue("Mockrift-Scenario-Applied")).isEmpty();
    }
    pool.shutdown();
    JsonNode logged = mapper.readTree(mgmt("GET", "/api/v1/mocks/" + s.mockId() + "/calls?limit=50", null).body()).get("items");
    boolean sawScenario = false;
    for (JsonNode c : logged) {
      sawScenario |= c.get("scenarios").size() == 1 && c.get("scenarios").get(0).asText().equals("insufficient-balance");
    }
    assertThat(sawScenario).isTrue();
  }

  @Test
  void laterNamesWinOnTheSameTargetAndHeaderScenariosOutrankScenariosForEveryone() throws Exception {
    Setup s = setup("Precedence");
    scenario(s, "Fail 503", "[" + eff("status", "endpointId", s.endpointId(), "{\"status\":503}", "{\"type\":\"always\"}") + "]");
    scenario(s, "Fail 500", "[" + eff("status", "endpointId", s.endpointId(), "{\"status\":500}", "{\"type\":\"always\"}") + "]");
    String ok = scenario(s, "Fine", "[" + eff("use_response", "endpointId", s.endpointId(), "{\"responseId\":\"" + s.okId() + "\"}", "{\"type\":\"always\"}") + "]");
    String fail503 = mapper.readTree(mgmt("GET", "/api/v1/mocks/" + s.mockId(), null).body()).get("scenarios").get(0).get("id").asText();
    // comma separated: the later name wins on the same endpoint
    assertThat(call("POST", s.slug(), "/transfers", "{}", "Mockrift-Scenario", "fail-503,fail-500").statusCode()).isEqualTo(500);
    assertThat(call("POST", s.slug(), "/transfers", "{}", "Mockrift-Scenario", "fail-500,fail-503").statusCode()).isEqualTo(503);
    // a scenario for everyone applies to calls with no header
    assertThat(mgmt("POST", "/api/v1/mocks/" + s.mockId() + "/scenarios/" + fail503 + "/activation", "{}").statusCode()).isEqualTo(200);
    HttpResponse<String> everyone = call("POST", s.slug(), "/transfers", "{}");
    assertThat(everyone.statusCode()).isEqualTo(503);
    assertThat(everyone.headers().firstValue("Mockrift-Scenario-Applied")).contains("fail-503");
    // the header scenario outranks the one for everyone
    assertThat(call("POST", s.slug(), "/transfers", "{}", "Mockrift-Scenario", "fine").statusCode()).isEqualTo(201);
    assertThat(call("POST", s.slug(), "/transfers", "{}", "Mockrift-Scenario", "unknown-name").statusCode()).as("an unknown name is ignored").isEqualTo(503);
    assertThat(mgmt("DELETE", "/api/v1/mocks/" + s.mockId() + "/scenarios/" + fail503 + "/activation", null).statusCode()).isEqualTo(204);
    assertThat(call("POST", s.slug(), "/transfers", "{}").statusCode()).isEqualTo(201);
    assertThat(ok).isNotBlank();
  }

  @Test
  void patternsAreDeterministicPerSessionAndRestartWhenTheSessionIsReset() throws Exception {
    Setup s = setup("Patterns");
    scenario(s, "Third fails", "[" + eff("status", "endpointId", s.endpointId(), "{\"status\":503}", "{\"type\":\"every_nth\",\"n\":3}") + "]");
    scenario(s, "First two fail", "[" + eff("status", "endpointId", s.endpointId(), "{\"status\":429}", "{\"type\":\"next_n\",\"n\":2}") + "]");
    List<Integer> a = new ArrayList<>();
    List<Integer> b = new ArrayList<>();
    for (int i = 0; i < 6; i++) {
      a.add(call("POST", s.slug(), "/transfers", "{}", "Mockrift-Scenario", "third-fails", "Mockrift-Session", "run-a").statusCode());
      b.add(call("POST", s.slug(), "/transfers", "{}", "Mockrift-Scenario", "third-fails", "Mockrift-Session", "run-b").statusCode());
    }
    assertThat(a).containsExactly(201, 201, 503, 201, 201, 503);
    assertThat(b).as("another session counts on its own").containsExactly(201, 201, 503, 201, 201, 503);
    List<Integer> firstTwo = new ArrayList<>();
    for (int i = 0; i < 4; i++) {
      firstTwo.add(call("POST", s.slug(), "/transfers", "{}", "Mockrift-Scenario", "first-two-fail", "Mockrift-Session", "run-c").statusCode());
    }
    assertThat(firstTwo).containsExactly(429, 429, 201, 201);
    // resetting the session starts the count again
    assertThat(mgmt("POST", "/api/v1/mocks/" + s.mockId() + "/sessions/run-c/reset", null).statusCode()).isEqualTo(200);
    assertThat(call("POST", s.slug(), "/transfers", "{}", "Mockrift-Scenario", "first-two-fail", "Mockrift-Session", "run-c").statusCode()).isEqualTo(429);
  }

  @Test
  void delayTimeoutAndConnectionResetAreAppliedAndRecorded() throws Exception {
    Setup s = setup("Network");
    scenario(s, "Slow", "[" + eff("delay", "endpointId", s.endpointId(), "{\"delayMs\":400}", "{\"type\":\"always\"}") + "]");
    scenario(s, "Hang", "[" + eff("timeout", "endpointId", s.endpointId(), "{\"delayMs\":300}", "{\"type\":\"always\"}") + "]");
    scenario(s, "Cut", "[" + eff("reset_connection", "endpointId", s.endpointId(), "{}", "{\"type\":\"always\"}") + "]");
    long t0 = System.nanoTime();
    HttpResponse<String> slow = call("POST", s.slug(), "/transfers", "{}", "Mockrift-Scenario", "slow");
    assertThat((System.nanoTime() - t0) / 1_000_000).isGreaterThanOrEqualTo(400);
    assertThat(slow.statusCode()).as("delay modifies, it does not replace").isEqualTo(201);
    HttpResponse<String> hang = call("POST", s.slug(), "/transfers", "{}", "Mockrift-Scenario", "hang");
    assertThat(hang.statusCode()).isEqualTo(504);
    org.junit.jupiter.api.Assertions.assertThrows(java.io.IOException.class, () -> call("POST", s.slug(), "/transfers", "{}", "Mockrift-Scenario", "cut"));
    String fault = jdbc.queryForObject("SELECT response->>'fault' FROM mock_calls WHERE mock_id = ?::uuid AND scenarios @> '[\"cut\"]'::jsonb ORDER BY occurred_at DESC LIMIT 1", String.class, s.mockId());
    assertThat(fault).isEqualTo("connection_reset");
  }

  @Test
  void anActivationShowsInStatusWithWhoAndExpiresByItself() throws Exception {
    Setup s = setup("Expiry");
    String id = scenario(s, "Brief", "[" + eff("status", "endpointId", s.endpointId(), "{\"status\":503}", "{\"type\":\"always\"}") + "]");
    String until = OffsetDateTime.now().plusSeconds(2).toString();
    HttpResponse<String> on = mgmt("POST", "/api/v1/mocks/" + s.mockId() + "/scenarios/" + id + "/activation", "{\"until\":\"" + until + "\"}");
    assertThat(on.statusCode()).as(on.body()).isEqualTo(200);
    assertThat(mapper.readTree(on.body()).get("by").asText()).isEqualTo("admin token");
    JsonNode status = mapper.readTree(mgmt("GET", "/api/v1/status", null).body()).get("scenarios");
    boolean listed = false;
    for (JsonNode a : status) {
      listed |= a.get("scenarioId").asText().equals(id) && a.get("scenarioName").asText().equals("Brief") && !a.get("until").isNull();
    }
    assertThat(listed).isTrue();
    assertThat(call("POST", s.slug(), "/transfers", "{}").statusCode()).isEqualTo(503);
    Thread.sleep(2300);
    assertThat(activations.expireDue()).isEqualTo(1);
    assertThat(call("POST", s.slug(), "/transfers", "{}").statusCode()).isEqualTo(201);
    assertThat(mapper.readTree(mgmt("GET", "/api/v1/status", null).body()).get("scenarios").toString()).doesNotContain(id);
    assertThat(jdbc.queryForObject("SELECT count(*) FROM activity WHERE action IN ('scenario.on','scenario.expired') AND sandbox_id = ?::uuid", Integer.class, s.mockId())).isEqualTo(2);
    // an expired activation is never served even before the scheduler runs
    jdbc.update("INSERT INTO mock_scenario_activations (id, mock_id, scenario_id, by_name, activated_at, until) VALUES (gen_random_uuid(), ?::uuid, ?::uuid, 'x', now() - interval '1 hour', now() - interval '1 minute')", s.mockId(), id);
    assertThat(call("POST", s.slug(), "/transfers", "{}").statusCode()).isEqualTo(201);
    assertThat(mgmt("POST", "/api/v1/mocks/" + s.mockId() + "/scenarios/" + id + "/activation", "{\"until\":\"2001-01-01T00:00:00Z\"}").statusCode()).isEqualTo(400);
  }

  @Test
  void aSecondBrowserHearsAboutScenarioChangesOverSseAndSubscribersAreCapped() throws Exception {
    Setup s = setup("Live");
    String id = scenario(s, "Toggle", "[" + eff("status", "endpointId", s.endpointId(), "{\"status\":503}", "{\"type\":\"always\"}") + "]");
    CompletableFuture<String> heard = new CompletableFuture<>();
    HttpResponse<java.io.InputStream> stream = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + env.getProperty("local.server.port") + "/api/v1/events"))
        .header("Authorization", "Bearer " + TOKEN).GET().build(), HttpResponse.BodyHandlers.ofInputStream());
    assertThat(stream.statusCode()).isEqualTo(200);
    Thread reader = new Thread(() -> {
      try (BufferedReader r = new BufferedReader(new InputStreamReader(stream.body()))) {
        String line;
        String event = "";
        while ((line = r.readLine()) != null) {
          if (line.startsWith("event:")) {
            event = line.substring(6).trim();
          } else if (line.startsWith("data:") && event.equals("scenario_changed")) {
            heard.complete(line.substring(5).trim());
            return;
          }
        }
      } catch (Exception e) {
        heard.completeExceptionally(e);
      }
    });
    reader.setDaemon(true);
    reader.start();
    mgmt("POST", "/api/v1/mocks/" + s.mockId() + "/scenarios/" + id + "/activation", "{}");
    assertThat(heard.get(5, TimeUnit.SECONDS)).contains(s.mockId());
    // the cap (2 in this test) refuses further streams instead of buffering without bound
    HttpResponse<java.io.InputStream> second = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + env.getProperty("local.server.port") + "/api/v1/events"))
        .header("Authorization", "Bearer " + TOKEN).GET().build(), HttpResponse.BodyHandlers.ofInputStream());
    assertThat(second.statusCode()).isEqualTo(200);
    HttpResponse<String> third = mgmt("GET", "/api/v1/events", null);
    assertThat(third.statusCode()).isEqualTo(503);
    assertThat(third.body()).contains("TOO_MANY_SUBSCRIBERS");
    stream.body().close();
    second.body().close();
  }

  @Test
  void aStateScenarioMovesRecordsAndWebhookScenariosShapeTheEvent() throws Exception {
    String[] m = createMock("Flows");
    JsonNode res = post(m[0], "resource", "{\"name\":\"transfers\",\"states\":[\"PROCESSING\",\"SUCCESS\",\"FAILED\"],\"initialState\":\"PROCESSING\","
        + "\"stateChanges\":[{\"from\":\"PROCESSING\",\"to\":\"SUCCESS\",\"trigger\":{\"type\":\"after\",\"afterMs\":0},\"emits\":\"transfer.completed\"},"
        + "{\"from\":\"PROCESSING\",\"to\":\"FAILED\",\"trigger\":{\"type\":\"scenario\"},\"emits\":\"transfer.failed\"}]}");
    String rid = res.get("id").asText();
    post(m[0], "endpoint", "{\"method\":\"POST\",\"path\":\"/transfers\",\"data\":{\"action\":\"create\",\"resourceId\":\"" + rid + "\"},\"responses\":[{\"status\":202,\"body\":\"{{record}}\"}]}");
    post(m[0], "scenario", "{\"name\":\"Fails\",\"effects\":[" + eff("move_to_state", "resourceId", rid, "{\"state\":\"FAILED\"}", "{\"type\":\"always\"}") + "]}");
    post(m[0], "scenario", "{\"name\":\"Twice\",\"effects\":[" + eff("webhook_duplicate", "resourceId", rid, "{}", "{\"type\":\"always\"}") + "]}");
    post(m[0], "scenario", "{\"name\":\"Silent\",\"effects\":[" + eff("webhook_drop", "resourceId", rid, "{}", "{\"type\":\"always\"}") + "]}");

    String failedId = mapper.readTree(call("POST", m[1], "/transfers", "{}", "Mockrift-Scenario", "fails").body()).get("id").asText();
    assertThat(jdbc.queryForObject("SELECT state FROM mock_records WHERE mock_id = ?::uuid AND record_id = ?", String.class, m[0], failedId)).isEqualTo("FAILED");
    assertThat(jdbc.queryForObject("SELECT event_type FROM mock_events WHERE mock_id = ?::uuid AND record_id = ?", String.class, m[0], failedId)).isEqualTo("transfer.failed");
    assertThat(machine.runDue(10)).as("the time-based change was cancelled when the record moved").isZero();

    String twiceId = mapper.readTree(call("POST", m[1], "/transfers", "{}", "Mockrift-Scenario", "twice").body()).get("id").asText();
    machine.runDue(10);
    assertThat(jdbc.queryForObject("SELECT duplicates FROM mock_events WHERE mock_id = ?::uuid AND record_id = ?", Integer.class, m[0], twiceId)).isEqualTo(1);
    String silentId = mapper.readTree(call("POST", m[1], "/transfers", "{}", "Mockrift-Scenario", "silent").body()).get("id").asText();
    machine.runDue(10);
    assertThat(jdbc.queryForObject("SELECT dropped FROM mock_events WHERE mock_id = ?::uuid AND record_id = ?", Boolean.class, m[0], silentId)).isTrue();
    assertThat(jdbc.queryForObject("SELECT scenarios::text FROM mock_events WHERE mock_id = ?::uuid AND record_id = ?", String.class, m[0], silentId)).contains("silent");
  }

  @Test
  void aScenarioPointingAtAMissingResponseIsRefusedWithAFieldError() throws Exception {
    Setup s = setup("Invalid scenario");
    HttpResponse<String> r = mgmt("POST", "/api/v1/mocks/" + s.mockId() + "/items/scenario", "{\"item\":{\"name\":\"Bad\",\"effects\":["
        + eff("use_response", "endpointId", s.endpointId(), "{\"responseId\":\"" + java.util.UUID.randomUUID() + "\"}", "{\"type\":\"percent\",\"n\":150}") + "]}}");
    assertThat(r.statusCode()).isEqualTo(422);
    assertThat(r.body()).contains("effects[0].params.responseId").contains("Pick one of the endpoint's responses.").contains("Percent must be between 1 and 100.");
  }
}
