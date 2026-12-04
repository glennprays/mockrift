package dev.mockrift;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.mockrift.simulation.state.IdempotencyPurge;
import dev.mockrift.simulation.state.TransitionWorker;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HexFormat;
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
 * ADR-0007 acceptance: Idempotency-Key on create endpoints. Time is a
 * controllable clock; the background worker and purge are off and driven
 * explicitly.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class MockriftIdempotencyTests {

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
    registry.add("mockrift.simulation.idempotency.ttl", () -> "PT10M");
  }

  @TestConfiguration
  static class FakeClockConfig {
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

  private static final String DEFINITION = """
      {"schemaVersion":"0.3","name":"payments",
       "entities":[{"type":"transfer","states":["PROCESSING","SUCCESS"],"initialState":"PROCESSING",
         "transitions":[{"from":"PROCESSING","to":"SUCCESS","afterMs":10000}]}],
       "endpoints":[
         {"method":"POST","path":"/transfers","entity":{"type":"transfer","action":"create","idempotencyKey":"optional"},
          "response":{"status":202,"bodyJson":{"transferId":"{{instance.key}}","status":"{{instance.state}}",
            "referenceId":"{{jsonPath request.body '$.referenceId'}}"}}},
         {"method":"POST","path":"/payouts","entity":{"type":"transfer","action":"create","idempotencyKey":"required"},
          "response":{"status":201,"delayMs":1500,"bodyJson":{"payoutId":"{{instance.key}}"}}},
         {"method":"GET","path":"/transfers/{id}","entity":{"type":"transfer","action":"read","keyPathParam":"id"},
          "response":{"status":200,"bodyJson":{"transferId":"{{instance.key}}","status":"{{instance.state}}"}}}]}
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
  IdempotencyPurge purge;

  @Autowired
  JdbcTemplate jdbc;

  private final ObjectMapper mapper = new ObjectMapper();
  private final HttpClient http = HttpClient.newHttpClient();

  @BeforeEach
  void quiesce() {
    jdbc.update("UPDATE scheduled_transitions SET status = 'CANCELLED' WHERE status IN ('PENDING', 'WAITING')");
    jdbc.update("DELETE FROM idempotency_records");
  }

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

  private JsonNode json(String body) throws Exception {
    return mapper.readTree(body);
  }

  /** Publishes DEFINITION under slug; returns the sandbox id. */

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

  private UUID publish(String slug) throws Exception {
    String id = json(mgmt("POST", "/api/v1/sandboxes", "{\"name\":\"S\",\"slug\":\"" + slug + "\"}").body())
        .get("id").asText();
    mgmt("POST", "/api/v1/sandboxes/" + id + "/drafts", "{}");
    String etag = mgmt("GET", "/api/v1/sandboxes/" + id + "/revisions/1", null)
        .headers().firstValue("ETag").orElseThrow().replace("\"", "");
    assertThat(mgmt("PUT", "/api/v1/sandboxes/" + id + "/drafts/1", DEFINITION, "If-Match", etag).statusCode())
        .isEqualTo(200);
    HttpResponse<String> published = mgmt("POST", "/api/v1/sandboxes/" + id + "/drafts/1/publish", null);
    assertThat(published.statusCode()).as(published.body()).isEqualTo(200);
    return UUID.fromString(id);
  }

  /** headerPairs: name, value, name, value … (a name may repeat). */
  private HttpResponse<String> post(String slug, String pathAndQuery, String body, String... headerPairs)
      throws Exception {
    HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(
            "http://127.0.0.1:" + listenerPortHolder.port() + "/s/" + slug + pathAndQuery))
        .POST(HttpRequest.BodyPublishers.ofString(body));
    for (int i = 0; i < headerPairs.length; i += 2) {
      b.header(headerPairs[i], headerPairs[i + 1]);
    }
    return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
  }

  private HttpResponse<String> get(String slug, String path) throws Exception {
    return http.send(HttpRequest.newBuilder(URI.create(
            "http://127.0.0.1:" + listenerPortHolder.port() + "/s/" + slug + path)).GET().build(),
        HttpResponse.BodyHandlers.ofString());
  }

  private int instances(UUID sandboxId) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM simulation_instances i JOIN simulation_runs r ON r.id = i.run_id "
            + "WHERE r.sandbox_id = ? AND r.status = 'ACTIVE'", Integer.class, sandboxId);
  }

  private static String replayed(HttpResponse<String> res) {
    return res.headers().firstValue("Idempotent-Replayed").orElse(null);
  }

  private static String errorCode(HttpResponse<String> res) throws Exception {
    return new ObjectMapper().readTree(res.body()).get("error").get("code").asText();
  }

  @Test
  void sameKeyAndBodyReplaysTheFirstResponse() throws Exception {
    UUID id = publish("idem-replay");
    HttpResponse<String> first = post("idem-replay", "/transfers", "{\"referenceId\":\"R-1\"}", "Idempotency-Key", "K-1");
    HttpResponse<String> second = post("idem-replay", "/transfers", "{\"referenceId\":\"R-1\"}", "Idempotency-Key", "K-1");

    assertThat(first.statusCode()).isEqualTo(202);
    assertThat(replayed(first)).isNull();
    assertThat(second.statusCode()).isEqualTo(202);
    assertThat(second.body()).isEqualTo(first.body());
    assertThat(replayed(second)).isEqualTo("true");
    assertThat(instances(id)).isEqualTo(1);
    assertThat(jdbc.queryForObject("SELECT instance_count FROM simulation_runs WHERE sandbox_id = ? AND status = 'ACTIVE'",
        Integer.class, id)).isEqualTo(1);
  }

  @Test
  void replayIgnoresStateChanges() throws Exception {
    publish("idem-state");
    HttpResponse<String> first = post("idem-state", "/transfers", "{}", "Idempotency-Key", "K-1");
    String key = json(first.body()).get("transferId").asText();

    clock.advance(Duration.ofSeconds(10));
    assertThat(worker.runOnce()).isEqualTo(1);
    assertThat(json(get("idem-state", "/transfers/" + key).body()).get("status").asText()).isEqualTo("SUCCESS");

    HttpResponse<String> replay = post("idem-state", "/transfers", "{}", "Idempotency-Key", "K-1");
    assertThat(json(replay.body()).get("status").asText()).isEqualTo("PROCESSING");
    assertThat(replay.body()).isEqualTo(first.body());
  }

  @Test
  void sameKeyDifferentRequestIsRejected() throws Exception {
    UUID id = publish("idem-reuse");
    post("idem-reuse", "/transfers", "{\"referenceId\":\"A\"}", "Idempotency-Key", "K-1");

    HttpResponse<String> otherBody = post("idem-reuse", "/transfers", "{\"referenceId\":\"B\"}", "Idempotency-Key", "K-1");
    HttpResponse<String> otherQuery = post("idem-reuse", "/transfers?x=1", "{\"referenceId\":\"A\"}", "Idempotency-Key", "K-1");

    assertThat(otherBody.statusCode()).isEqualTo(422);
    assertThat(errorCode(otherBody)).isEqualTo("IDEMPOTENCY_KEY_REUSED");
    assertThat(otherQuery.statusCode()).isEqualTo(422);
    assertThat(instances(id)).isEqualTo(1);
  }

  @Test
  void keysAreScopedPerEndpoint() throws Exception {
    UUID id = publish("idem-scope");
    HttpResponse<String> transfer = post("idem-scope", "/transfers", "{}", "Idempotency-Key", "K-1");
    HttpResponse<String> payout = post("idem-scope", "/payouts", "{}", "Idempotency-Key", "K-1");

    assertThat(transfer.statusCode()).isEqualTo(202);
    assertThat(payout.statusCode()).isEqualTo(201);
    assertThat(replayed(payout)).isNull();
    assertThat(instances(id)).isEqualTo(2);
  }

  @Test
  void missingKeyOnRequiredEndpointIsRejected() throws Exception {
    UUID id = publish("idem-required");
    HttpResponse<String> missing = post("idem-required", "/payouts", "{}");

    assertThat(missing.statusCode()).isEqualTo(400);
    assertThat(errorCode(missing)).isEqualTo("IDEMPOTENCY_KEY_REQUIRED");
    assertThat(instances(id)).isZero();
    assertThat(post("idem-required", "/payouts", "{}", "Idempotency-Key", "K-1").statusCode()).isEqualTo(201);
  }

  @Test
  void invalidKeysAreRejected() throws Exception {
    UUID id = publish("idem-invalid");
    HttpResponse<String> tooLong = post("idem-invalid", "/transfers", "{}", "Idempotency-Key", "k".repeat(256));
    HttpResponse<String> twice = post("idem-invalid", "/transfers", "{}", "Idempotency-Key", "a", "Idempotency-Key", "b");

    assertThat(tooLong.statusCode()).isEqualTo(400);
    assertThat(errorCode(tooLong)).isEqualTo("IDEMPOTENCY_KEY_INVALID");
    assertThat(twice.statusCode()).isEqualTo(400);
    assertThat(errorCode(twice)).isEqualTo("IDEMPOTENCY_KEY_INVALID");
    assertThat(instances(id)).isZero();
    assertThat(post("idem-invalid", "/transfers", "{}", "Idempotency-Key", "k".repeat(255)).statusCode()).isEqualTo(202);
  }

  @Test
  void noKeyKeepsCreatingInstances() throws Exception {
    UUID id = publish("idem-nokey");
    String a = json(post("idem-nokey", "/transfers", "{}").body()).get("transferId").asText();
    String b = json(post("idem-nokey", "/transfers", "{}").body()).get("transferId").asText();

    assertThat(a).isNotEqualTo(b);
    assertThat(instances(id)).isEqualTo(2);
    assertThat(jdbc.queryForObject("SELECT count(*) FROM idempotency_records", Integer.class)).isZero();
  }

  @Test
  void concurrentDuplicatesCreateOneInstance() throws Exception {
    UUID id = publish("idem-race");
    int threads = 8;
    CountDownLatch start = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(threads);
    List<HttpResponse<String>> results = new ArrayList<>();
    try {
      List<Future<HttpResponse<String>>> futures = new ArrayList<>();
      for (int i = 0; i < threads; i++) {
        futures.add(pool.submit(() -> {
          start.await();
          return post("idem-race", "/payouts", "{}", "Idempotency-Key", "K-RACE");
        }));
      }
      start.countDown();
      for (Future<HttpResponse<String>> f : futures) {
        results.add(f.get());
      }
    } finally {
      pool.shutdownNow();
    }

    int fresh = 0;
    String payoutId = null;
    for (HttpResponse<String> r : results) {
      assertThat(r.statusCode()).as(r.body()).isIn(201, 409);
      if (r.statusCode() == 409) {
        assertThat(errorCode(r)).isEqualTo("IDEMPOTENCY_KEY_IN_PROGRESS");
        assertThat(r.headers().firstValue("Retry-After")).contains("1");
      } else {
        String current = json(r.body()).get("payoutId").asText();
        assertThat(payoutId == null || payoutId.equals(current)).isTrue();
        payoutId = current;
        if (replayed(r) == null) {
          fresh++;
        }
      }
    }
    assertThat(fresh).isEqualTo(1);
    assertThat(instances(id)).isEqualTo(1);
    assertThat(jdbc.queryForObject("SELECT count(*) FROM idempotency_records", Integer.class)).isEqualTo(1);

    long t0 = System.nanoTime();
    HttpResponse<String> replay = post("idem-race", "/payouts", "{}", "Idempotency-Key", "K-RACE");
    assertThat(replay.statusCode()).isEqualTo(201);
    assertThat(replayed(replay)).isEqualTo("true");
    assertThat(json(replay.body()).get("payoutId").asText()).isEqualTo(payoutId);
    assertThat((System.nanoTime() - t0) / 1_000_000).as("replay skips the 1500 ms stub delay").isLessThan(1000);
  }

  @Test
  void expiredKeyStartsANewInstance() throws Exception {
    publish("idem-expiry");
    String first = json(post("idem-expiry", "/transfers", "{}", "Idempotency-Key", "K-1").body())
        .get("transferId").asText();

    clock.advance(Duration.ofMinutes(10).minusMillis(1));
    HttpResponse<String> beforeExpiry = post("idem-expiry", "/transfers", "{}", "Idempotency-Key", "K-1");
    assertThat(replayed(beforeExpiry)).isEqualTo("true");
    assertThat(json(beforeExpiry.body()).get("transferId").asText()).isEqualTo(first);

    clock.advance(Duration.ofMillis(1));
    HttpResponse<String> atExpiry = post("idem-expiry", "/transfers", "{}", "Idempotency-Key", "K-1");
    assertThat(atExpiry.statusCode()).isEqualTo(202);
    assertThat(replayed(atExpiry)).isNull();
    assertThat(json(atExpiry.body()).get("transferId").asText()).isNotEqualTo(first);
  }

  @Test
  void purgeDeletesOnlyExpiredRecords() throws Exception {
    publish("idem-purge");
    post("idem-purge", "/transfers", "{}", "Idempotency-Key", "K-1");
    post("idem-purge", "/transfers", "{}", "Idempotency-Key", "K-2");
    clock.advance(Duration.ofMinutes(10));
    post("idem-purge", "/transfers", "{}", "Idempotency-Key", "K-3");

    assertThat(purge.runOnce()).isEqualTo(2);
    assertThat(jdbc.queryForObject("SELECT count(*) FROM idempotency_records", Integer.class)).isEqualTo(1);
    assertThat(replayed(post("idem-purge", "/transfers", "{}", "Idempotency-Key", "K-3"))).isEqualTo("true");
  }

  @Test
  void limitReachedLeavesNoRecord() throws Exception {
    UUID id = publish("idem-limit");
    for (int i = 0; i < 3; i++) {
      assertThat(post("idem-limit", "/transfers", "{}").statusCode()).isEqualTo(202);
    }
    HttpResponse<String> limited = post("idem-limit", "/transfers", "{}", "Idempotency-Key", "K-LIMIT");

    assertThat(limited.statusCode()).isEqualTo(429);
    assertThat(errorCode(limited)).isEqualTo("INSTANCE_LIMIT_REACHED");
    assertThat(jdbc.queryForObject("SELECT count(*) FROM idempotency_records", Integer.class)).isZero();

    republishWithStateChange(id.toString(), DEFINITION, "\"afterMs\":10000", "\"afterMs\":10001");
    HttpResponse<String> fresh = post("idem-limit", "/transfers", "{}", "Idempotency-Key", "K-LIMIT");
    assertThat(fresh.statusCode()).isEqualTo(202);
    assertThat(replayed(fresh)).isNull();
  }

  @Test
  void idempotencyKeyIsNotLoggedOrStored() throws Exception {
    UUID id = publish("idem-secret");
    post("idem-secret", "/transfers", "{}", "Idempotency-Key", "K-SECRET");

    JsonNode log = json(mgmt("GET", "/api/v1/sandboxes/" + id + "/requests", null).body());
    assertThat(log.get("items").get(0).get("request").get("headers").has("Idempotency-Key")).isFalse();

    String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
        .digest("ep-1\nK-SECRET".getBytes(StandardCharsets.UTF_8)));
    assertThat(jdbc.queryForObject("SELECT count(*) FROM idempotency_records WHERE key_hash = ?", Integer.class, hash))
        .isEqualTo(1);
    assertThat(jdbc.queryForObject(
        "SELECT count(*) FROM idempotency_records WHERE response_headers LIKE '%K-SECRET%' "
            + "OR convert_from(response_body, 'UTF8') LIKE '%K-SECRET%'", Integer.class)).isZero();
  }
}
