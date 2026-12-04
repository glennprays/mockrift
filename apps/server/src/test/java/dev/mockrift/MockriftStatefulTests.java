package dev.mockrift;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.mockrift.simulation.state.TransitionWorker;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * P2-01 acceptance: per-instance state machines on the mock listener. The
 * background worker is disabled and time is a controllable clock, so every
 * transition is applied explicitly with worker.runOnce() at a known instant.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class MockriftStatefulTests {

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
    registry.add("mockrift.simulation.max-instances-per-run", () -> 3);
  }

  @TestConfiguration
  static class FakeClockConfig {
    // Not named "clock": bean overriding is off, a second "clock" bean fails startup.
    @Bean
    @Primary
    MutableClock testClock() {
      return new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
    }
  }

  static final class MutableClock extends Clock {
    private final AtomicReference<Instant> now;

    MutableClock(Instant start) {
      this.now = new AtomicReference<>(start);
    }

    void advance(Duration d) {
      now.updateAndGet(i -> i.plus(d));
    }

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return now.get();
    }
  }

  private static final String STATEFUL = """
      {"schemaVersion":"0.3","name":"payments",
       "entities":[{"type":"transfer","states":["PROCESSING","SETTLING","SUCCESS"],"initialState":"PROCESSING",
         "transitions":[{"from":"PROCESSING","to":"SETTLING","afterMs":10000},
                        {"from":"SETTLING","to":"SUCCESS","afterMs":2000}]}],
       "endpoints":[
         {"method":"POST","path":"/transfers","entity":{"type":"transfer","action":"create"},
          "response":{"status":202,"bodyJson":{"transferId":"{{instance.key}}","status":"{{instance.state}}",
            "referenceId":"{{jsonPath request.body '$.referenceId'}}"}}},
         {"method":"GET","path":"/transfers/{id}","entity":{"type":"transfer","action":"read","keyPathParam":"id"},
          "response":{"status":200,"bodyJson":{"transferId":"{{instance.key}}","status":"{{instance.state}}",
            "updatedAt":"{{instance.updatedAt}}"}}}]}
      """;

  @Autowired
  Environment env;

  @Autowired
  dev.mockrift.simulation.infrastructure.MockListenerConfiguration.ListenerPortHolder listenerPortHolder;

  @Autowired
  MutableClock clock;

  @Autowired
  TransitionWorker worker;

  @Autowired
  JdbcTemplate jdbc;

  private final ObjectMapper mapper = new ObjectMapper();
  private final HttpClient http = HttpClient.newHttpClient();

  /** The context, database and clock are shared: earlier tests' pending transitions must not count here. */
  @BeforeEach
  void quiesce() {
    jdbc.update("UPDATE scheduled_transitions SET status = 'CANCELLED' WHERE status IN ('PENDING', 'WAITING')");
  }

  private int mgmtPort() {
    return Integer.parseInt(env.getProperty("local.server.port"));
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


  /** Publishes revision 2 of a draft that changes a transition's timing, confirming the state restart. */
  private void republishWithStateChange(String id, String definition, String from, String to) throws Exception {
    assertThat(mgmt("POST", "/api/v1/sandboxes/" + id + "/drafts", "{\"fromRevision\":1}").statusCode()).isEqualTo(201);
    String etag = mgmt("GET", "/api/v1/sandboxes/" + id + "/revisions/2", null)
        .headers().firstValue("ETag").orElseThrow().replace("\"", "");
    assertThat(mgmt("PUT", "/api/v1/sandboxes/" + id + "/drafts/2", definition.replace(from, to), "If-Match", etag)
        .statusCode()).isEqualTo(200);
    String checksum = json(mgmt("GET", "/api/v1/sandboxes/" + id + "/drafts/2/publish-preview", null).body())
        .get("checksum").asText();
    assertThat(mgmt("POST", "/api/v1/sandboxes/" + id + "/drafts/2/publish",
        "{\"confirmChecksum\":\"" + checksum + "\"}").statusCode()).isEqualTo(200);
  }

  private String publishDefinition(String slug, String definition) throws Exception {
    String id = json(mgmt("POST", "/api/v1/sandboxes", "{\"name\":\"S\",\"slug\":\"" + slug + "\"}").body())
        .get("id").asText();
    mgmt("POST", "/api/v1/sandboxes/" + id + "/drafts", "{}");
    String etag = mgmt("GET", "/api/v1/sandboxes/" + id + "/revisions/1", null)
        .headers().firstValue("ETag").orElseThrow().replace("\"", "");
    HttpResponse<String> put = mgmt("PUT", "/api/v1/sandboxes/" + id + "/drafts/1", definition, "If-Match", etag);
    assertThat(put.statusCode()).isEqualTo(200);
    HttpResponse<String> publish = mgmt("POST", "/api/v1/sandboxes/" + id + "/drafts/1/publish", null);
    if (publish.statusCode() != 200) {
      throw new IllegalStateException("publish failed " + publish.statusCode() + ": " + publish.body());
    }
    return id;
  }

  private HttpResponse<String> createTransfer(String slug, String body) throws Exception {
    return http.send(HttpRequest.newBuilder(
            URI.create("http://127.0.0.1:" + listenerPortHolder.port() + "/s/" + slug + "/transfers"))
        .header("Content-Type", "application/json")
        .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
  }

  /** POSTs a transfer and returns its key. */
  private String create(String slug) throws Exception {
    HttpResponse<String> res = createTransfer(slug, "{\"referenceId\":\"R\"}");
    assertThat(res.statusCode()).as(res.body()).isEqualTo(202);
    return json(res.body()).get("transferId").asText();
  }

  private HttpResponse<String> read(String slug, String key) throws Exception {
    return http.send(HttpRequest.newBuilder(
            URI.create("http://127.0.0.1:" + listenerPortHolder.port() + "/s/" + slug + "/transfers/" + key))
        .GET().build(), HttpResponse.BodyHandlers.ofString());
  }

  private String stateOf(String slug, String key) throws Exception {
    HttpResponse<String> res = read(slug, key);
    assertThat(res.statusCode()).as(res.body()).isEqualTo(200);
    return json(res.body()).get("status").asText();
  }

  @Test
  void createReturnsDistinctInstancesInInitialState() throws Exception {
    publishDefinition("st-distinct", STATEFUL);

    HttpResponse<String> first = createTransfer("st-distinct", "{\"referenceId\":\"R-1\"}");
    HttpResponse<String> second = createTransfer("st-distinct", "{\"referenceId\":\"R-2\"}");

    assertThat(first.statusCode()).isEqualTo(202);
    assertThat(second.statusCode()).isEqualTo(202);
    JsonNode a = json(first.body());
    JsonNode b = json(second.body());
    assertThat(a.get("status").asText()).isEqualTo("PROCESSING");
    assertThat(b.get("status").asText()).isEqualTo("PROCESSING");
    assertThat(UUID.fromString(a.get("transferId").asText()))
        .isNotEqualTo(UUID.fromString(b.get("transferId").asText()));
    assertThat(a.get("referenceId").asText()).isEqualTo("R-1");
    assertThat(b.get("referenceId").asText()).isEqualTo("R-2");
  }

  @Test
  void readIsUnchangedBeforeDueTime() throws Exception {
    publishDefinition("st-before", STATEFUL);
    String key = create("st-before");

    clock.advance(Duration.ofMillis(9999));
    assertThat(worker.runOnce()).isZero();
    assertThat(stateOf("st-before", key)).isEqualTo("PROCESSING");
  }

  @Test
  void transitionCommitsAtExactlyTheDueInstant() throws Exception {
    publishDefinition("st-exact", STATEFUL);
    String key = create("st-exact");

    clock.advance(Duration.ofSeconds(10));
    assertThat(stateOf("st-exact", key)).as("reads never transition").isEqualTo("PROCESSING");
    assertThat(worker.runOnce()).isEqualTo(1);
    assertThat(stateOf("st-exact", key)).isEqualTo("SETTLING");
  }

  @Test
  void chainedTransitionKeepsItsOriginalDueTime() throws Exception {
    publishDefinition("st-chain", STATEFUL);
    String key = create("st-chain");

    clock.advance(Duration.ofSeconds(10));
    assertThat(worker.runOnce()).isEqualTo(1);
    clock.advance(Duration.ofMillis(1999));
    assertThat(worker.runOnce()).isZero();
    clock.advance(Duration.ofMillis(1));
    assertThat(worker.runOnce()).isEqualTo(1);
    assertThat(stateOf("st-chain", key)).isEqualTo("SUCCESS");
    assertThat(worker.runOnce()).isZero();
  }

  @Test
  void instancesAdvanceIndependently() throws Exception {
    publishDefinition("st-indep", STATEFUL);
    String a = create("st-indep");
    clock.advance(Duration.ofSeconds(6));
    String b = create("st-indep");
    clock.advance(Duration.ofSeconds(4));

    assertThat(worker.runOnce()).isEqualTo(1);
    assertThat(stateOf("st-indep", a)).isEqualTo("SETTLING");
    assertThat(stateOf("st-indep", b)).isEqualTo("PROCESSING");
  }

  @Test
  void unknownKeyReturnsNotFoundEnvelope() throws Exception {
    publishDefinition("st-unknown", STATEFUL);

    for (String key : List.of(UUID.randomUUID().toString(), "k".repeat(65))) {
      HttpResponse<String> res = read("st-unknown", key);
      assertThat(res.statusCode()).isEqualTo(404);
      JsonNode error = json(res.body()).get("error");
      assertThat(error.get("code").asText()).isEqualTo("INSTANCE_NOT_FOUND");
      assertThat(UUID.fromString(error.get("requestId").asText())).isNotNull();
    }
  }

  @Test
  void republishStartsACleanRun() throws Exception {
    String id = publishDefinition("st-republish", STATEFUL);
    String key = create("st-republish");

    republishWithStateChange(id, STATEFUL, "\"afterMs\":10000", "\"afterMs\":10001");

    HttpResponse<String> old = read("st-republish", key);
    assertThat(old.statusCode()).isEqualTo(404);
    assertThat(json(old.body()).get("error").get("code").asText()).isEqualTo("INSTANCE_NOT_FOUND");

    clock.advance(Duration.ofSeconds(20));
    assertThat(worker.runOnce()).isZero();
    assertThat(jdbc.queryForObject("SELECT state FROM simulation_instances WHERE entity_key = ?", String.class, key))
        .isEqualTo("PROCESSING");
    UUID sandboxId = UUID.fromString(id);
    assertThat(jdbc.queryForObject("SELECT count(*) FROM simulation_runs WHERE sandbox_id = ?", Integer.class, sandboxId))
        .isEqualTo(2);
    assertThat(jdbc.queryForObject(
        "SELECT count(*) FROM simulation_runs WHERE sandbox_id = ? AND status = 'ACTIVE'", Integer.class, sandboxId))
        .isEqualTo(1);
  }

  @Test
  void archiveEndsTheRun() throws Exception {
    String id = publishDefinition("st-archive", STATEFUL);
    String key = create("st-archive");

    assertThat(mgmt("POST", "/api/v1/sandboxes/" + id + "/archive", null).statusCode()).isEqualTo(200);

    assertThat(jdbc.queryForObject("SELECT status FROM simulation_runs WHERE sandbox_id = ?", String.class,
        UUID.fromString(id))).isEqualTo("ENDED");
    HttpResponse<String> res = read("st-archive", key);
    assertThat(res.statusCode()).isEqualTo(404);
    assertThat(json(res.body()).get("error").get("code").asText()).isEqualTo("NO_MATCH");
  }

  @Test
  void instanceLimitIsEnforced() throws Exception {
    String id = publishDefinition("st-limit", STATEFUL);
    for (int i = 0; i < 3; i++) {
      create("st-limit");
    }

    HttpResponse<String> fourth = createTransfer("st-limit", "{}");
    assertThat(fourth.statusCode()).isEqualTo(429);
    assertThat(json(fourth.body()).get("error").get("code").asText()).isEqualTo("INSTANCE_LIMIT_REACHED");
    assertThat(jdbc.queryForObject("SELECT instance_count FROM simulation_runs WHERE sandbox_id = ?", Integer.class,
        UUID.fromString(id))).isEqualTo(3);
  }

  @Test
  void concurrentWorkersApplyEachTransitionOnce() throws Exception {
    String id = publishDefinition("st-concurrent", STATEFUL);
    for (int i = 0; i < 3; i++) {
      create("st-concurrent");
    }
    clock.advance(Duration.ofSeconds(10));

    int threads = 8;
    CountDownLatch start = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(threads);
    try {
      List<Future<Integer>> results = new ArrayList<>();
      for (int i = 0; i < threads; i++) {
        results.add(pool.submit(() -> {
          start.await();
          return worker.runOnce();
        }));
      }
      start.countDown();
      int total = 0;
      for (Future<Integer> f : results) {
        total += f.get();
      }
      assertThat(total).isEqualTo(3);
    } finally {
      pool.shutdownNow();
    }

    String runFilter = "run_id = (SELECT id FROM simulation_runs WHERE sandbox_id = ? AND status = 'ACTIVE')";
    UUID sandboxId = UUID.fromString(id);
    assertThat(jdbc.queryForList("SELECT version FROM simulation_instances WHERE " + runFilter, Long.class, sandboxId))
        .containsExactly(1L, 1L, 1L);
    assertThat(jdbc.queryForObject(
        "SELECT count(*) FROM scheduled_transitions t JOIN simulation_instances i ON i.id = t.instance_id "
            + "WHERE t.status = 'DONE' AND i." + runFilter, Integer.class, sandboxId))
        .isEqualTo(3);
  }

  @Test
  void statefulRequestsAreLoggedAsMatched() throws Exception {
    String id = publishDefinition("st-log", STATEFUL);
    create("st-log");

    JsonNode log = json(mgmt("GET", "/api/v1/sandboxes/" + id + "/requests?matched=true", null).body());
    assertThat(log.get("total").asInt()).isEqualTo(1);
    assertThat(log.get("items").get(0).get("status").asInt()).isEqualTo(202);
  }

  @Test
  void instancesEndpointListsTheActiveRun() throws Exception {
    String id = json(mgmt("POST", "/api/v1/sandboxes", "{\"name\":\"S\",\"slug\":\"st-list\"}").body())
        .get("id").asText();
    JsonNode empty = json(mgmt("GET", "/api/v1/sandboxes/" + id + "/instances", null).body());
    assertThat(empty.get("run").isNull()).isTrue();
    assertThat(empty.get("total").asLong()).isZero();

    mgmt("POST", "/api/v1/sandboxes/" + id + "/drafts", "{}");
    String etag = mgmt("GET", "/api/v1/sandboxes/" + id + "/revisions/1", null)
        .headers().firstValue("ETag").orElseThrow().replace("\"", "");
    assertThat(mgmt("PUT", "/api/v1/sandboxes/" + id + "/drafts/1", STATEFUL, "If-Match", etag).statusCode())
        .isEqualTo(200);
    assertThat(mgmt("POST", "/api/v1/sandboxes/" + id + "/drafts/1/publish", null).statusCode()).isEqualTo(200);
    create("st-list");
    create("st-list");

    JsonNode listed = json(mgmt("GET", "/api/v1/sandboxes/" + id + "/instances", null).body());
    assertThat(listed.get("total").asLong()).isEqualTo(2);
    assertThat(listed.get("run").get("revision").asInt()).isEqualTo(1);
    for (JsonNode item : listed.get("items")) {
      assertThat(item.get("entityType").asText()).isEqualTo("transfer");
      assertThat(item.get("state").asText()).isEqualTo("PROCESSING");
      assertThat(item.get("version").asLong()).isZero();
      assertThat(item.get("nextTransition").get("targetState").asText()).isEqualTo("SETTLING");
    }

    clock.advance(Duration.ofSeconds(12));
    assertThat(worker.runOnce()).isEqualTo(2);
    assertThat(worker.runOnce()).isEqualTo(2);

    JsonNode done = json(mgmt("GET", "/api/v1/sandboxes/" + id + "/instances", null).body());
    for (JsonNode item : done.get("items")) {
      assertThat(item.get("state").asText()).isEqualTo("SUCCESS");
      assertThat(item.get("nextTransition").isNull()).isTrue();
    }
    assertThat(mgmt("GET", "/api/v1/sandboxes/" + id + "/instances?size=101", null).statusCode()).isEqualTo(400);
  }
}
