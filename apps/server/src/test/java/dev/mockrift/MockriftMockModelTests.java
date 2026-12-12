package dev.mockrift;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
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

/** Workbench v2 slice 1: items, field errors, item-scoped conflicts, reset rule, revisions, rollback. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class MockriftMockModelTests {

  private static final String TOKEN = "model-test-admin-token-0123456789";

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

  @Autowired Environment env;
  @Autowired JdbcTemplate jdbc;

  private final ObjectMapper mapper = new ObjectMapper();
  private final HttpClient http = HttpClient.newHttpClient();

  private HttpResponse<String> call(String method, String path, String body) throws Exception {
    HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(
        "http://127.0.0.1:" + env.getProperty("local.server.port") + path))
        .header("Authorization", "Bearer " + TOKEN);
    if (body != null) {
      b.header("Content-Type", "application/json");
    }
    b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
    return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
  }

  private JsonNode json(HttpResponse<String> r) throws Exception {
    return mapper.readTree(r.body());
  }

  private String createMock(String name) throws Exception {
    HttpResponse<String> r = call("POST", "/api/v1/mocks", "{\"name\":\"" + name + "\"}");
    assertThat(r.statusCode()).isEqualTo(201);
    assertThat(json(r).get("signingSecret").asText()).startsWith("whsec_");
    return json(r).get("mock").get("id").asText();
  }

  private static String endpoint(String method, String path, int status) {
    return "{\"item\":{\"method\":\"" + method + "\",\"path\":\"" + path + "\",\"responses\":[{\"status\":" + status
        + ",\"body\":{\"ok\":true}}]}}";
  }

  private JsonNode saveOk(String mock, String kind, String body) throws Exception {
    HttpResponse<String> r = call("POST", "/api/v1/mocks/" + mock + "/items/" + kind, body);
    assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
    return json(r);
  }

  @Test
  void aSaveIsLiveAtOnceWithAServerGeneratedIdAndARevision() throws Exception {
    String mock = createMock("Orders");
    JsonNode saved = saveOk(mock, "endpoint", endpoint("post", "/orders", 201));
    assertThat(saved.get("revision").asInt()).isEqualTo(2);
    assertThat(saved.get("item").get("method").asText()).isEqualTo("POST");
    String id = saved.get("item").get("id").asText();
    assertThat(java.util.UUID.fromString(id)).isNotNull();
    assertThat(saved.get("item").get("responses").get(0).get("id").asText()).isNotBlank();

    JsonNode view = json(call("GET", "/api/v1/mocks/" + mock, null));
    assertThat(view.get("currentRevision").asInt()).isEqualTo(2);
    assertThat(view.get("endpoints").get(0).get("touchedRevision").asInt()).isEqualTo(2);
    assertThat(jdbc.queryForObject("SELECT current_revision FROM mocks WHERE id = ?::uuid", Integer.class, mock)).isEqualTo(2);
    assertThat(jdbc.queryForObject("SELECT count(*) FROM mock_revisions WHERE mock_id = ?::uuid", Integer.class, mock)).isEqualTo(2);
    assertThat(jdbc.queryForObject("SELECT snapshot->'endpoints'->0->>'id' FROM mock_revisions WHERE mock_id = ?::uuid AND number = 2",
        String.class, mock)).isEqualTo(id);
  }

  @Test
  void validationErrorsAreAddressedToFieldsInWordsAndNothingIsWritten() throws Exception {
    String mock = createMock("Invalid");
    HttpResponse<String> r = call("POST", "/api/v1/mocks/" + mock + "/items/endpoint",
        "{\"item\":{\"method\":\"POST\",\"path\":\"orders\",\"responses\":[{\"status\":700},{\"status\":200}]}}");
    assertThat(r.statusCode()).isEqualTo(422);
    JsonNode details = json(r).get("error").get("details");
    List<String> fields = new java.util.ArrayList<>();
    details.forEach(d -> fields.add(d.get("field").asText()));
    assertThat(fields).contains("path", "responses[0].status");
    assertThat(r.body()).contains("Status must be a number from 100 to 599.").contains("The path must start with /.")
        .doesNotContain("$.").doesNotContain("does not match");
    assertThat(jdbc.queryForObject("SELECT current_revision FROM mocks WHERE id = ?::uuid", Integer.class, mock)).isEqualTo(1);
    assertThat(jdbc.queryForObject("SELECT count(*) FROM mock_items WHERE mock_id = ?::uuid", Integer.class, mock)).isZero();
  }

  @Test
  void aConflictIsRaisedOnlyForTheSameItemAndForceIsAudited() throws Exception {
    String mock = createMock("Conflicts");
    JsonNode a = saveOk(mock, "endpoint", endpoint("GET", "/a", 200)).get("item");
    JsonNode b = saveOk(mock, "endpoint", endpoint("GET", "/b", 200)).get("item");
    int base = 3;

    // someone saves A after the editor loaded it at revision 3
    ((com.fasterxml.jackson.databind.node.ObjectNode) a).put("name", "theirs");
    HttpResponse<String> theirs = call("PUT", "/api/v1/mocks/" + mock + "/items/endpoint/" + a.get("id").asText(),
        "{\"baseRevision\":" + base + ",\"item\":" + a + "}");
    assertThat(theirs.statusCode()).isEqualTo(200);

    // another editor saves B from the same base: no conflict, nothing is lost
    ((com.fasterxml.jackson.databind.node.ObjectNode) b).put("name", "mine-b");
    assertThat(call("PUT", "/api/v1/mocks/" + mock + "/items/endpoint/" + b.get("id").asText(),
        "{\"baseRevision\":" + base + ",\"item\":" + b + "}").statusCode()).isEqualTo(200);

    // the same item from the old base conflicts and carries their version
    ((com.fasterxml.jackson.databind.node.ObjectNode) a).put("name", "mine-a");
    HttpResponse<String> conflict = call("PUT", "/api/v1/mocks/" + mock + "/items/endpoint/" + a.get("id").asText(),
        "{\"baseRevision\":" + base + ",\"item\":" + a + "}");
    assertThat(conflict.statusCode()).isEqualTo(409);
    JsonNode err = json(conflict).get("error");
    assertThat(err.get("code").asText()).isEqualTo("SAVE_CONFLICT");
    assertThat(err.get("details").get(0).get("item").get("name").asText()).isEqualTo("theirs");
    assertThat(err.get("details").get(0).get("revision").asInt()).isEqualTo(4);

    // keep mine
    HttpResponse<String> forced = call("PUT", "/api/v1/mocks/" + mock + "/items/endpoint/" + a.get("id").asText(),
        "{\"baseRevision\":" + base + ",\"force\":true,\"item\":" + a + "}");
    assertThat(forced.statusCode()).isEqualTo(200);
    JsonNode view = json(call("GET", "/api/v1/mocks/" + mock, null));
    List<String> names = new java.util.ArrayList<>();
    view.get("endpoints").forEach(e -> names.add(e.get("name").asText()));
    assertThat(names).containsExactlyInAnyOrder("mine-a", "mine-b");
    assertThat(jdbc.queryForObject("SELECT count(*) FROM activity WHERE action = 'item.force_save' AND sandbox_id = ?::uuid",
        Integer.class, mock)).isEqualTo(1);
  }

  @Test
  void concurrentSavesToDifferentItemsAreAllKept() throws Exception {
    String mock = createMock("Parallel");
    int n = 8;
    CountDownLatch go = new CountDownLatch(1);
    var pool = Executors.newFixedThreadPool(n);
    List<Future<Integer>> results = new java.util.ArrayList<>();
    for (int i = 0; i < n; i++) {
      String path = "/p" + i;
      Callable<Integer> task = () -> {
        go.await();
        return call("POST", "/api/v1/mocks/" + mock + "/items/endpoint", endpoint("GET", path, 200)).statusCode();
      };
      results.add(pool.submit(task));
    }
    go.countDown();
    for (Future<Integer> f : results) {
      assertThat(f.get()).isEqualTo(201);
    }
    pool.shutdown();
    assertThat(jdbc.queryForObject("SELECT count(*) FROM mock_items WHERE mock_id = ?::uuid", Integer.class, mock)).isEqualTo(n);
    assertThat(jdbc.queryForObject("SELECT current_revision FROM mocks WHERE id = ?::uuid", Integer.class, mock)).isEqualTo(n + 1);
    // every revision is a full snapshot and the numbers are contiguous
    assertThat(jdbc.queryForList("SELECT number FROM mock_revisions WHERE mock_id = ?::uuid ORDER BY number", Integer.class, mock))
        .containsExactly(1, 2, 3, 4, 5, 6, 7, 8, 9);
    assertThat(jdbc.queryForObject("SELECT jsonb_array_length(snapshot->'endpoints') FROM mock_revisions "
        + "WHERE mock_id = ?::uuid AND number = 9", Integer.class, mock)).isEqualTo(n);
  }

  @Test
  void aSnapshotThatCannotCompileRollsTheWholeSaveBack() throws Exception {
    String mock = createMock("Clash");
    saveOk(mock, "endpoint", endpoint("GET", "/things/{id}", 200));
    HttpResponse<String> clash = call("POST", "/api/v1/mocks/" + mock + "/items/endpoint", endpoint("GET", "/things/{other}", 200));
    assertThat(clash.statusCode()).isEqualTo(422);
    assertThat(clash.body()).contains("Another endpoint already handles GET /things/{other}");
    assertThat(jdbc.queryForObject("SELECT current_revision FROM mocks WHERE id = ?::uuid", Integer.class, mock)).isEqualTo(2);
    assertThat(jdbc.queryForObject("SELECT count(*) FROM mock_items WHERE mock_id = ?::uuid", Integer.class, mock)).isEqualTo(1);
    assertThat(jdbc.queryForObject("SELECT count(*) FROM mock_revisions WHERE mock_id = ?::uuid", Integer.class, mock)).isEqualTo(2);
  }

  @Test
  void changingStatesNeedsConfirmationAndClearsOnlyThatResourcesDataEverywhere() throws Exception {
    String mock = createMock("Payments");
    JsonNode transfers = saveOk(mock, "resource",
        "{\"item\":{\"name\":\"transfers\",\"states\":[\"PROCESSING\",\"SUCCESS\"],\"initialState\":\"PROCESSING\","
            + "\"initialRecords\":[{\"id\":\"t1\",\"amount\":10}]}}").get("item");
    JsonNode other = saveOk(mock, "resource", "{\"item\":{\"name\":\"payouts\",\"initialRecords\":[{\"id\":\"p1\"}]}}").get("item");
    String tid = transfers.get("id").asText();
    String pid = other.get("id").asText();
    // two sessions with live data for both resources
    for (String session : List.of("shared", "ci-1")) {
      jdbc.update("INSERT INTO mock_sessions (mock_id, session_key, created_at, last_used_at) VALUES (?::uuid, ?, now(), now())", mock, session);
      for (String res : List.of(tid, pid)) {
        jdbc.update("INSERT INTO mock_records (mock_id, session_key, resource_id, record_id, data, state, created_at, updated_at) "
            + "VALUES (?::uuid, ?, ?::uuid, 'x', '{}'::jsonb, NULL, now(), now())", mock, session, res);
      }
      jdbc.update("INSERT INTO mock_pending_changes (id, mock_id, session_key, resource_id, record_id, state_change_id, expected_state, "
          + "target_state, due_at) VALUES (gen_random_uuid(), ?::uuid, ?, ?::uuid, 'x', gen_random_uuid(), 'PROCESSING', 'SUCCESS', now())",
          mock, session, tid);
    }
    ((com.fasterxml.jackson.databind.node.ObjectNode) transfers).putArray("states").add("PROCESSING").add("SUCCESS").add("FAILED");
    String body = "{\"baseRevision\":3,\"item\":" + transfers + "}";

    HttpResponse<String> asks = call("PUT", "/api/v1/mocks/" + mock + "/items/resource/" + tid, body);
    assertThat(asks.statusCode()).isEqualTo(409);
    JsonNode err = json(asks).get("error");
    assertThat(err.get("code").asText()).isEqualTo("RESET_REQUIRED");
    JsonNode first = err.get("details").get(0);
    assertThat(first.get("resourceName").asText()).isEqualTo("transfers");
    assertThat(first.get("sessions")).hasSize(2);
    assertThat(first.get("sessions").get(0).get("records").asInt()).isEqualTo(1);
    assertThat(first.get("sessions").get(0).get("pending").asInt()).isEqualTo(1);
    // nothing was touched by the refused save
    assertThat(jdbc.queryForObject("SELECT count(*) FROM mock_records WHERE mock_id = ?::uuid", Integer.class, mock)).isEqualTo(4);
    assertThat(jdbc.queryForObject("SELECT current_revision FROM mocks WHERE id = ?::uuid", Integer.class, mock)).isEqualTo(3);

    HttpResponse<String> ok = call("PUT", "/api/v1/mocks/" + mock + "/items/resource/" + tid,
        "{\"baseRevision\":3,\"confirmReset\":true,\"item\":" + transfers + "}");
    assertThat(ok.statusCode()).as(ok.body()).isEqualTo(200);
    assertThat(jdbc.queryForObject("SELECT count(*) FROM mock_records WHERE mock_id = ?::uuid AND resource_id = ?::uuid",
        Integer.class, mock, tid)).isZero();
    assertThat(jdbc.queryForObject("SELECT count(*) FROM mock_pending_changes WHERE mock_id = ?::uuid", Integer.class, mock)).isZero();
    // the other resource keeps its data
    assertThat(jdbc.queryForObject("SELECT count(*) FROM mock_records WHERE mock_id = ?::uuid AND resource_id = ?::uuid",
        Integer.class, mock, pid)).isEqualTo(2);
  }

  @Test
  void aRestoreIsANewRevisionAndAnItemRestoreLeavesTheRestAlone() throws Exception {
    String mock = createMock("History");
    JsonNode a = saveOk(mock, "endpoint", endpoint("GET", "/a", 200)).get("item");
    String aid = a.get("id").asText();
    ((com.fasterxml.jackson.databind.node.ObjectNode) a).put("name", "v2");
    assertThat(call("PUT", "/api/v1/mocks/" + mock + "/items/endpoint/" + aid,
        "{\"baseRevision\":2,\"item\":" + a + "}").statusCode()).isEqualTo(200);
    saveOk(mock, "endpoint", endpoint("GET", "/b", 200));

    HttpResponse<String> restored = call("POST", "/api/v1/mocks/" + mock + "/revisions/2/restore",
        "{\"items\":[{\"kind\":\"endpoint\",\"id\":\"" + aid + "\"}]}");
    assertThat(restored.statusCode()).as(restored.body()).isEqualTo(200);
    assertThat(json(restored).get("revision").asInt()).isEqualTo(5);
    JsonNode view = json(call("GET", "/api/v1/mocks/" + mock, null));
    assertThat(view.get("endpoints")).hasSize(2);
    assertThat(view.get("endpoints").get(0).get("name").asText()).isEmpty();
    assertThat(jdbc.queryForObject("SELECT kind FROM mock_revisions WHERE mock_id = ?::uuid AND number = 5", String.class, mock))
        .isEqualTo("restore");
    // revisions are immutable
    org.junit.jupiter.api.Assertions.assertThrows(org.springframework.dao.DataAccessException.class,
        () -> jdbc.update("UPDATE mock_revisions SET by_name = 'x'"));

    // whole-mock restore to revision 2 removes /b
    assertThat(call("POST", "/api/v1/mocks/" + mock + "/revisions/2/restore", "{}").statusCode()).isEqualTo(200);
    assertThat(json(call("GET", "/api/v1/mocks/" + mock, null)).get("endpoints")).hasSize(1);
    assertThat(json(call("GET", "/api/v1/mocks/" + mock + "/revisions", null)).get("items").get(0).get("number").asInt()).isEqualTo(6);
  }

  @Test
  void deletingAResourceStillUsedByAnEndpointIsRefused() throws Exception {
    String mock = createMock("Integrity");
    JsonNode res = saveOk(mock, "resource", "{\"item\":{\"name\":\"orders\"}}").get("item");
    String rid = res.get("id").asText();
    saveOk(mock, "endpoint", "{\"item\":{\"method\":\"POST\",\"path\":\"/orders\",\"data\":{\"action\":\"create\",\"resourceId\":\""
        + rid + "\"},\"responses\":[{\"status\":201}]}}");
    HttpResponse<String> r = call("DELETE", "/api/v1/mocks/" + mock + "/items/resource/" + rid, null);
    assertThat(r.statusCode()).isEqualTo(409);
    assertThat(json(r).get("error").get("code").asText()).isEqualTo("IN_USE");
    assertThat(jdbc.queryForObject("SELECT count(*) FROM mock_items WHERE mock_id = ?::uuid AND kind = 'resource'", Integer.class, mock)).isEqualTo(1);
  }
}
