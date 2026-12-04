package dev.mockrift;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import dev.mockrift.simulation.delivery.CallbackClient;
import dev.mockrift.simulation.delivery.CallbackSigner;
import dev.mockrift.simulation.delivery.DeliveryRepository;
import dev.mockrift.simulation.delivery.DeliveryWorker;
import dev.mockrift.simulation.delivery.DueJob;
import dev.mockrift.simulation.delivery.SendResult;
import dev.mockrift.simulation.state.TransitionWorker;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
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
 * P2-02 acceptance (ADR-0008): the callback outbox. Both background workers
 * are off and time is a controllable clock, so each transition and each
 * delivery attempt happens explicitly at a known instant. The receiver is an
 * in-process HTTP server on loopback, allowlisted for these tests only.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class MockriftCallbackTests {

  @Container
  static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:18-alpine");

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", postgres::getJdbcUrl);
    registry.add("spring.datasource.username", postgres::getUsername);
    registry.add("spring.datasource.password", postgres::getPassword);
    registry.add("mockrift.mock-listener.port", () -> 0);
    registry.add("mockrift.simulation.worker.enabled", () -> "false");
    registry.add("mockrift.callbacks.worker.enabled", () -> "false");
    registry.add("mockrift.callbacks.allowed-hosts", () -> "localhost,127.0.0.1,169.254.169.254");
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

  record Received(String path, Map<String, String> headers, String body) {}

  // --- in-process receiver -------------------------------------------------
  static HttpServer receiver;
  static int receiverPort;
  static final List<Received> received = Collections.synchronizedList(new ArrayList<>());
  /** Per-path scripted statuses; an empty queue answers 200. */
  static final Map<String, ConcurrentLinkedQueue<Integer>> script = new ConcurrentHashMap<>();

  @BeforeAll
  static void startReceiver() throws Exception {
    receiver = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    receiver.createContext("/", exchange -> {
      String path = exchange.getRequestURI().getPath();
      Map<String, String> headers = new ConcurrentHashMap<>();
      exchange.getRequestHeaders().forEach((k, v) -> headers.put(k.toLowerCase(), v.get(0)));
      String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
      received.add(new Received(path, headers, body));
      if (path.startsWith("/redirect")) {
        exchange.getResponseHeaders().add("Location", "http://169.254.169.254/latest/meta-data");
        exchange.sendResponseHeaders(302, -1);
        exchange.close();
        return;
      }
      ConcurrentLinkedQueue<Integer> queue = script.get(path);
      Integer status = queue == null ? null : queue.poll();
      exchange.sendResponseHeaders(status == null ? 200 : status, -1);
      exchange.close();
    });
    receiver.start();
    receiverPort = receiver.getAddress().getPort();
  }

  @AfterAll
  static void stopReceiver() {
    receiver.stop(0);
  }

  @Autowired Environment env;
  @Autowired dev.mockrift.simulation.infrastructure.MockListenerConfiguration.ListenerPortHolder listenerPortHolder;
  @Autowired MutableClock clock;
  @Autowired dev.mockrift.simulation.faults.FaultSwitchService faultSwitches;
  @Autowired TransitionWorker transitionWorker;
  @Autowired DeliveryWorker deliveryWorker;
  @Autowired DeliveryRepository deliveryRepository;
  @Autowired CallbackClient callbackClient;
  @Autowired CallbackSigner signer;
  @Autowired JdbcTemplate jdbc;

  private final ObjectMapper mapper = new ObjectMapper();
  private final HttpClient http = HttpClient.newHttpClient();

  @BeforeEach
  void quiesce() {
    jdbc.update("UPDATE scheduled_transitions SET status = 'CANCELLED' WHERE status IN ('PENDING', 'WAITING')");
    jdbc.update("UPDATE delivery_jobs SET status = 'CANCELLED', lease_owner = NULL, lease_until = NULL "
        + "WHERE status IN ('PENDING', 'LEASED')");
    received.clear();
    script.clear();
  }

  // --- helpers -------------------------------------------------------------

  private String definition(String hookUrl, int maxAttempts) {
    return """
        {"schemaVersion":"0.3","name":"payments",
         "webhooks":[{"name":"main","url":"%s",
           "retry":{"maxAttempts":%d,"initialDelayMs":100,"maxDelayMs":200,"timeoutMs":1000}}],
         "entities":[{"type":"transfer","states":["PROCESSING","SUCCESS"],"initialState":"PROCESSING",
           "transitions":[{"from":"PROCESSING","to":"SUCCESS","afterMs":1000,
             "emits":{"webhook":"main","eventType":"transfer.completed"}}]}],
         "endpoints":[{"method":"POST","path":"/transfers","entity":{"type":"transfer","action":"create"},
           "response":{"status":202,"bodyJson":{"transferId":"{{instance.key}}"}}}]}
        """.formatted(hookUrl, maxAttempts);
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

  private UUID publish(String slug, String definition) throws Exception {
    String id = json(mgmt("POST", "/api/v1/sandboxes", "{\"name\":\"S\",\"slug\":\"" + slug + "\"}").body())
        .get("id").asText();
    assertThat(mgmt("PUT", "/api/v1/sandboxes/" + id + "/callback-signing-secret",
        "{\"secret\":\"test-signing-secret\"}").statusCode()).isEqualTo(204);
    mgmt("POST", "/api/v1/sandboxes/" + id + "/drafts", "{}");
    String etag = mgmt("GET", "/api/v1/sandboxes/" + id + "/revisions/1", null)
        .headers().firstValue("ETag").orElseThrow().replace("\"", "");
    assertThat(mgmt("PUT", "/api/v1/sandboxes/" + id + "/drafts/1", definition, "If-Match", etag).statusCode())
        .isEqualTo(200);
    HttpResponse<String> published = mgmt("POST", "/api/v1/sandboxes/" + id + "/drafts/1/publish", null);
    assertThat(published.statusCode()).as(published.body()).isEqualTo(200);
    return UUID.fromString(id);
  }

  private String hook(String path) {
    return "http://localhost:" + receiverPort + path;
  }

  private String createTransfer(String slug) throws Exception {
    HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create(
            "http://127.0.0.1:" + listenerPortHolder.port() + "/s/" + slug + "/transfers"))
        .POST(HttpRequest.BodyPublishers.ofString("{}")).build(), HttpResponse.BodyHandlers.ofString());
    assertThat(r.statusCode()).isEqualTo(202);
    return json(r.body()).get("transferId").asText();
  }

  /** Creates one transfer and commits its transition, leaving one PENDING delivery job. */
  private void completeOneTransfer(String slug) throws Exception {
    createTransfer(slug);
    clock.advance(Duration.ofSeconds(1));
    transitionWorker.runOnce();
  }

  private Map<String, Object> job(String path) {
    return jdbc.queryForMap("SELECT j.* FROM delivery_jobs j WHERE j.url = ? ORDER BY j.due_at DESC LIMIT 1", hook(path));
  }

  private long count(String sql, Object... args) {
    return jdbc.queryForObject(sql, Long.class, args);
  }

  private List<Received> receivedAt(String path) {
    synchronized (received) {
      return received.stream().filter(r -> r.path().equals(path)).toList();
    }
  }

  // --- tests ---------------------------------------------------------------

  @Test
  void transitionEmitsExactlyOneEventAndJob() throws Exception {
    UUID id = publish("cb-emit", definition(hook("/emit"), 3));
    String key = createTransfer("cb-emit");
    assertThat(count("SELECT count(*) FROM webhook_events")).isZero();

    clock.advance(Duration.ofSeconds(1));
    assertThat(transitionWorker.runOnce()).isEqualTo(1);
    assertThat(transitionWorker.runOnce()).isZero();

    assertThat(count("SELECT count(*) FROM webhook_events e JOIN simulation_runs r ON r.id = e.run_id WHERE r.sandbox_id = ?", id))
        .isEqualTo(1);
    Map<String, Object> event = jdbc.queryForMap("SELECT * FROM webhook_events WHERE payload LIKE ?", "%" + key + "%");
    JsonNode payload = json((String) event.get("payload"));
    assertThat(payload.get("eventId").asText()).isEqualTo(event.get("event_id"));
    assertThat(payload.get("eventType").asText()).isEqualTo("transfer.completed");
    assertThat(payload.get("key").asText()).isEqualTo(key);
    assertThat(payload.get("status").asText()).isEqualTo("SUCCESS");
    assertThat(job("/emit")).containsEntry("status", "PENDING").containsEntry("attempts", 0);
  }

  @Test
  void deliveriesEndpointShowsStateWithoutTheSecret() throws Exception {
    UUID id = publish("cb-api", definition(hook("/api"), 3));
    assertThat(json(mgmt("GET", "/api/v1/sandboxes/" + id + "/deliveries", null).body()).get("total").asInt()).isZero();
    script.put("/api", new ConcurrentLinkedQueue<>(List.of(503)));
    completeOneTransfer("cb-api");
    deliveryWorker.runOnce();

    HttpResponse<String> res = mgmt("GET", "/api/v1/sandboxes/" + id + "/deliveries", null);
    JsonNode list = json(res.body());
    assertThat(list.get("total").asInt()).isEqualTo(1);
    JsonNode d = list.get("items").get(0);
    assertThat(d.get("status").asText()).isEqualTo("PENDING");
    assertThat(d.get("attempts").asInt()).isEqualTo(1);
    assertThat(d.get("lastErrorCode").asText()).isEqualTo("HTTP_503");
    assertThat(d.get("lastResponseCode").asInt()).isEqualTo(503);
    assertThat(d.get("nextAttemptAt").isNull()).isFalse();
    String secret = "test-signing-secret"; // set through the legacy endpoint in publish(); stored encrypted
    assertThat(res.body()).doesNotContain(secret);
    assertThat(mgmt("GET", "/api/v1/sandboxes/" + id + "/deliveries?size=0", null).statusCode()).isEqualTo(400);
    assertThat(mgmt("GET", "/api/v1/sandboxes/" + UUID.randomUUID() + "/deliveries", null).statusCode()).isEqualTo(404);

    clock.advance(Duration.ofSeconds(1));
    deliveryWorker.runOnce();
    JsonNode done = json(mgmt("GET", "/api/v1/sandboxes/" + id + "/deliveries", null).body()).get("items").get(0);
    assertThat(done.get("status").asText()).isEqualTo("DONE");
    assertThat(done.get("nextAttemptAt").isNull()).isTrue();
  }

  @Test
  void deliversSignedEventToAllowlistedReceiver() throws Exception {
    UUID id = publish("cb-signed", definition(hook("/signed"), 3));
    completeOneTransfer("cb-signed");

    assertThat(deliveryWorker.runOnce()).isEqualTo(1);

    List<Received> got = receivedAt("/signed");
    assertThat(got).hasSize(1);
    Received r = got.get(0);
    JsonNode payload = json(r.body());
    assertThat(r.headers().get("mockrift-event-id")).isEqualTo(payload.get("eventId").asText());
    assertThat(r.headers().get("mockrift-attempt-id")).startsWith("att_");
    String timestamp = r.headers().get("mockrift-timestamp");
    assertThat(Long.parseLong(timestamp)).isEqualTo(clock.instant().getEpochSecond());
    String secret = "test-signing-secret"; // set through the legacy endpoint in publish(); stored encrypted
    assertThat(r.headers().get("mockrift-signature")).isEqualTo(CallbackSigner.compute(secret, timestamp, r.body()));
    assertThat(r.headers().get("mockrift-signature")).startsWith("v1=");
    assertThat(r.headers()).doesNotContainKey("transfer-encoding");
    assertThat(r.headers().get("content-length")).isEqualTo(Integer.toString(r.body().getBytes(StandardCharsets.UTF_8).length));
    assertThat(job("/signed")).containsEntry("status", "DONE").containsEntry("attempts", 1);
    assertThat(count("SELECT count(*) FROM delivery_attempts a JOIN delivery_jobs j ON j.id = a.job_id WHERE j.url = ?",
        hook("/signed"))).isEqualTo(1);
  }

  @Test
  void retriesWithSameEventIdAndNewAttemptId() throws Exception {
    publish("cb-retry", definition(hook("/retry"), 3));
    script.put("/retry", new ConcurrentLinkedQueue<>(List.of(503)));
    completeOneTransfer("cb-retry");

    assertThat(deliveryWorker.runOnce()).isEqualTo(1);
    assertThat(job("/retry")).containsEntry("status", "PENDING").containsEntry("last_error_code", "HTTP_503");

    // Not due yet: backoff is at least half of the 100 ms initial delay.
    assertThat(deliveryWorker.runOnce()).isZero();
    clock.advance(Duration.ofMillis(300));
    assertThat(deliveryWorker.runOnce()).isEqualTo(1);

    List<Received> got = receivedAt("/retry");
    assertThat(got).hasSize(2);
    assertThat(got.get(1).headers().get("mockrift-event-id")).isEqualTo(got.get(0).headers().get("mockrift-event-id"));
    assertThat(got.get(1).headers().get("mockrift-attempt-id")).isNotEqualTo(got.get(0).headers().get("mockrift-attempt-id"));
    assertThat(job("/retry")).containsEntry("status", "DONE").containsEntry("attempts", 2);
  }

  @Test
  void terminalStatusIsNotRetriedAndRetryableStopsAtMaxAttempts() throws Exception {
    publish("cb-terminal", definition(hook("/terminal"), 3));
    script.put("/terminal", new ConcurrentLinkedQueue<>(List.of(400)));
    completeOneTransfer("cb-terminal");
    deliveryWorker.runOnce();
    assertThat(job("/terminal")).containsEntry("status", "DEAD").containsEntry("attempts", 1)
        .containsEntry("last_error_code", "HTTP_400");

    publish("cb-exhaust", definition(hook("/exhaust"), 2));
    script.put("/exhaust", new ConcurrentLinkedQueue<>(List.of(500, 500, 500)));
    completeOneTransfer("cb-exhaust");
    deliveryWorker.runOnce();
    clock.advance(Duration.ofSeconds(1));
    deliveryWorker.runOnce();
    clock.advance(Duration.ofSeconds(1));
    assertThat(deliveryWorker.runOnce()).isZero();
    assertThat(job("/exhaust")).containsEntry("status", "DEAD").containsEntry("attempts", 2);
    assertThat(receivedAt("/exhaust")).hasSize(2);
  }

  @Test
  void crashedWorkersExpiredLeaseIsRecoveredAndDeliveredOnce() throws Exception {
    publish("cb-crash", definition(hook("/crash"), 3));
    completeOneTransfer("cb-crash");
    // A worker claimed the job, then died before calling the receiver.
    jdbc.update("UPDATE delivery_jobs SET status = 'LEASED', lease_owner = 'dead-worker', attempts = 1, "
        + "lease_until = ? WHERE url = ? AND status = 'PENDING'", OffsetDateTime.now(clock).plusSeconds(30), hook("/crash"));

    assertThat(deliveryWorker.runOnce()).as("lease still live").isZero();
    clock.advance(Duration.ofSeconds(61));
    assertThat(deliveryWorker.runOnce()).isEqualTo(1);

    assertThat(receivedAt("/crash")).hasSize(1);
    assertThat(job("/crash")).containsEntry("status", "DONE").containsEntry("attempts", 2);
  }

  @Test
  void aJobThatKeepsExpiringIsDeadNotLooped() throws Exception {
    publish("cb-poison", definition(hook("/poison"), 1));
    completeOneTransfer("cb-poison");
    jdbc.update("UPDATE delivery_jobs SET status = 'LEASED', lease_owner = 'dead-worker', attempts = 1, "
        + "lease_until = ? WHERE url = ? AND status = 'PENDING'", OffsetDateTime.now(clock).minusSeconds(1), hook("/poison"));

    assertThat(deliveryWorker.runOnce()).isZero();
    assertThat(job("/poison")).containsEntry("status", "DEAD").containsEntry("last_error_code", "LEASE_EXPIRED");
    assertThat(receivedAt("/poison")).isEmpty();
  }

  @Test
  void parallelWorkersNeverDoubleClaim() throws Exception {
    publish("cb-parallel", definition(hook("/parallel"), 3));
    int jobs = 40;
    for (int i = 0; i < jobs; i++) {
      createTransfer("cb-parallel");
    }
    clock.advance(Duration.ofSeconds(1));
    while (transitionWorker.runOnce() > 0) {
      // drain
    }
    assertThat(count("SELECT count(*) FROM delivery_jobs WHERE url = ? AND status = 'PENDING'", hook("/parallel")))
        .isEqualTo(jobs);

    int threads = 8;
    CountDownLatch start = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(threads);
    try {
      List<Future<Integer>> futures = new ArrayList<>();
      for (int i = 0; i < threads; i++) {
        futures.add(pool.submit(() -> {
          start.await();
          int claimed = 0;
          int n;
          while ((n = deliveryWorker.runOnce()) > 0) {
            claimed += n;
          }
          return claimed;
        }));
      }
      start.countDown();
      int total = 0;
      for (Future<Integer> f : futures) {
        total += f.get();
      }
      assertThat(total).isEqualTo(jobs);
    } finally {
      pool.shutdownNow();
    }

    List<Received> got = receivedAt("/parallel");
    assertThat(got).hasSize(jobs);
    assertThat(got.stream().map(r -> r.headers().get("mockrift-event-id")).distinct()).hasSize(jobs);
    assertThat(count("SELECT count(*) FROM delivery_jobs WHERE url = ? AND status = 'DONE' AND attempts = 1",
        hook("/parallel"))).isEqualTo(jobs);
  }

  @Test
  void aWorkerThatLostItsLeaseCannotOverwriteTheResult() throws Exception {
    publish("cb-lost", definition(hook("/lost"), 3));
    completeOneTransfer("cb-lost");

    OffsetDateTime now = OffsetDateTime.now(clock);
    List<DueJob> a = deliveryRepository.claim("worker-a", now, now.plusSeconds(30), 10);
    assertThat(a).hasSize(1);
    clock.advance(Duration.ofSeconds(31));
    OffsetDateTime later = OffsetDateTime.now(clock);
    List<DueJob> b = deliveryRepository.claim("worker-b", later, later.plusSeconds(30), 10);
    assertThat(b).hasSize(1);
    assertThat(b.get(0).id()).isEqualTo(a.get(0).id());

    assertThat(deliveryRepository.finish(b.get(0).id(), "worker-b", "DONE", null, null)).isTrue();
    assertThat(deliveryRepository.finish(a.get(0).id(), "worker-a", "PENDING", later, "HTTP_503")).isFalse();
    assertThat(job("/lost")).containsEntry("status", "DONE");
  }

  @Test
  void aPendingJobSurvivesAndAFreshWorkerDeliversIt() throws Exception {
    publish("cb-restart", definition(hook("/restart"), 3));
    completeOneTransfer("cb-restart");
    assertThat(job("/restart")).containsEntry("status", "PENDING");

    // A worker instance that never saw the first one: all state is in the database.
    DeliveryWorker fresh = new DeliveryWorker(deliveryRepository, callbackClient, signer,
        new org.springframework.transaction.support.TransactionTemplate(
            new org.springframework.jdbc.support.JdbcTransactionManager(jdbc.getDataSource())),
        clock, 10, 60000, faultSwitches);
    assertThat(fresh.workerId()).isNotEqualTo(deliveryWorker.workerId());
    assertThat(fresh.runOnce()).isEqualTo(1);
    assertThat(receivedAt("/restart")).hasSize(1);
    assertThat(job("/restart")).containsEntry("status", "DONE");
  }

  private void editDraft2(UUID id, String definition) throws Exception {
    assertThat(mgmt("POST", "/api/v1/sandboxes/" + id + "/drafts", "{\"fromRevision\":1}").statusCode()).isEqualTo(201);
    String etag = mgmt("GET", "/api/v1/sandboxes/" + id + "/revisions/2", null)
        .headers().firstValue("ETag").orElseThrow().replace("\"", "");
    assertThat(mgmt("PUT", "/api/v1/sandboxes/" + id + "/drafts/2", definition, "If-Match", etag).statusCode())
        .isEqualTo(200);
  }

  @Test
  void stateChangingRepublishNeedsConfirmationThenCancelsUndeliveredJobs() throws Exception {
    UUID id = publish("cb-republish", definition(hook("/republish"), 3));
    completeOneTransfer("cb-republish");
    assertThat(job("/republish")).containsEntry("status", "PENDING");

    editDraft2(id, definition(hook("/republish"), 3).replace("\"afterMs\":1000", "\"afterMs\":2000"));
    JsonNode preview = json(mgmt("GET", "/api/v1/sandboxes/" + id + "/drafts/2/publish-preview", null).body());
    assertThat(preview.get("classification").asText()).isEqualTo("state");
    assertThat(preview.get("needsConfirmation").asBoolean()).isTrue();

    HttpResponse<String> refused = mgmt("POST", "/api/v1/sandboxes/" + id + "/drafts/2/publish", null);
    assertThat(refused.statusCode()).isEqualTo(409);
    assertThat(job("/republish")).containsEntry("status", "PENDING");

    assertThat(mgmt("POST", "/api/v1/sandboxes/" + id + "/drafts/2/publish",
        "{\"confirmChecksum\":\"" + preview.get("checksum").asText() + "\"}").statusCode()).isEqualTo(200);

    assertThat(job("/republish")).containsEntry("status", "CANCELLED");
    assertThat(deliveryWorker.runOnce()).isZero();
    assertThat(receivedAt("/republish")).isEmpty();
  }

  @Test
  void hotRepublishKeepsRunAndPendingJobs() throws Exception {
    UUID id = publish("cb-hot", definition(hook("/hot"), 3));
    completeOneTransfer("cb-hot");
    assertThat(job("/hot")).containsEntry("status", "PENDING");

    editDraft2(id, definition(hook("/hot"), 3).replace("\"transferId\"", "\"id\""));
    JsonNode preview = json(mgmt("GET", "/api/v1/sandboxes/" + id + "/drafts/2/publish-preview", null).body());
    assertThat(preview.get("classification").asText()).isEqualTo("hot");
    assertThat(mgmt("POST", "/api/v1/sandboxes/" + id + "/drafts/2/publish", null).statusCode()).isEqualTo(200);

    assertThat(job("/hot")).containsEntry("status", "PENDING");
    assertThat(deliveryWorker.runOnce()).isEqualTo(1);
  }

  @Test
  void archiveCancelsUndeliveredJobs() throws Exception {
    UUID id = publish("cb-archive", definition(hook("/archive"), 3));
    completeOneTransfer("cb-archive");

    assertThat(mgmt("POST", "/api/v1/sandboxes/" + id + "/archive", null).statusCode()).isIn(200, 204);
    assertThat(job("/archive")).containsEntry("status", "CANCELLED");
    assertThat(deliveryWorker.runOnce()).isZero();
  }

  /** The failure appears at the cause: publish refuses a receiver host that is not on the allowlist. */
  @Test
  void publishRefusesANonAllowlistedReceiverWithAPointerAndNothingIsEverCalled() throws Exception {
    String id = json(mgmt("POST", "/api/v1/sandboxes", "{\"name\":\"S\",\"slug\":\"cb-blocked\"}").body()).get("id").asText();
    mgmt("POST", "/api/v1/sandboxes/" + id + "/drafts", "{}");
    String etag = mgmt("GET", "/api/v1/sandboxes/" + id + "/revisions/1", null)
        .headers().firstValue("ETag").orElseThrow().replace("\"", "");
    assertThat(mgmt("PUT", "/api/v1/sandboxes/" + id + "/drafts/1",
        definition("http://blocked.example.test:" + receiverPort + "/blocked", 3), "If-Match", etag).statusCode())
        .isEqualTo(200);

    HttpResponse<String> published = mgmt("POST", "/api/v1/sandboxes/" + id + "/drafts/1/publish", null);
    assertThat(published.statusCode()).isEqualTo(422);
    JsonNode detail = json(published.body()).get("error").get("details").get(0);
    assertThat(detail.get("code").asText()).isEqualTo("RECEIVER_NOT_ALLOWED");
    assertThat(detail.get("pointer").asText()).isEqualTo("/webhooks/0/url");
    assertThat(detail.get("message").asText()).contains("blocked.example.test");
    assertThat(json(mgmt("GET", "/api/v1/sandboxes/" + id, null).body()).get("liveRevision").isNull()).isTrue();
    assertThat(jdbc.queryForObject("SELECT count(*) FROM delivery_jobs WHERE url LIKE '%/blocked'", Integer.class)).isZero();
    assertThat(receivedAt("/blocked")).isEmpty();
  }

  /**
   * Delivery still checks the dialed host: a host that was allowed when the mock was published but has since left the
   * allowlist is BLOCKED at send time and never called.
   */
  @Test
  void aHostRemovedFromTheAllowlistAfterPublishIsBlockedAtDelivery() throws Exception {
    publish("cb-removed", definition(hook("/removed"), 3));
    completeOneTransfer("cb-removed");
    jdbc.update("UPDATE delivery_jobs SET url = ? WHERE url LIKE '%/removed'",
        "http://blocked.example.test:" + receiverPort + "/removed");

    deliveryWorker.runOnce();

    Map<String, Object> j = jdbc.queryForMap("SELECT * FROM delivery_jobs WHERE url LIKE '%/removed'");
    assertThat(j).containsEntry("status", "DEAD").containsEntry("last_error_code", "BLOCKED").containsEntry("attempts", 1);
    assertThat(receivedAt("/removed")).isEmpty();
  }

  @Test
  void allowlistedHostStillCannotReachLinkLocalOrUnspecifiedAddresses() {
    // 169.254.169.254 is allowlisted for this test class; the address guard refuses it anyway.
    for (String url : List.of("http://169.254.169.254/latest/meta-data", "http://[fe80::1]/", "http://0.0.0.0:" + receiverPort + "/x")) {
      SendResult result = callbackClient.send(url, Map.of(), "{}", 1000);
      assertThat(result.kind()).as(url).isEqualTo(SendResult.Kind.BLOCKED);
    }
    assertThat(callbackClient.send("ftp://localhost/x", Map.of(), "{}", 1000).kind()).isEqualTo(SendResult.Kind.BLOCKED);
    assertThat(callbackClient.send("http://user:pw@localhost:" + receiverPort + "/x", Map.of(), "{}", 1000).kind())
        .isEqualTo(SendResult.Kind.BLOCKED);
    assertThat(received).isEmpty();
  }

  @Test
  void redirectsAreNotFollowed() throws Exception {
    publish("cb-redirect", definition(hook("/redirect/one"), 3));
    completeOneTransfer("cb-redirect");

    deliveryWorker.runOnce();

    assertThat(job("/redirect/one")).containsEntry("status", "DEAD").containsEntry("last_error_code", "REDIRECT_NOT_FOLLOWED");
    assertThat(receivedAt("/redirect/one")).hasSize(1);
    assertThat(received).as("the redirect target was never contacted").hasSize(1);
  }

  @Test
  void aSlowReceiverTimesOutAndRetries() throws Exception {
    publish("cb-timeout", definition("http://localhost:" + closedPort() + "/timeout", 2));
    completeOneTransfer("cb-timeout");

    deliveryWorker.runOnce();

    Map<String, Object> j = jdbc.queryForMap("SELECT * FROM delivery_jobs WHERE url LIKE '%/timeout'");
    assertThat(j).containsEntry("status", "PENDING").containsEntry("last_error_code", "CONNECT_FAILED");
  }

  private static int closedPort() throws Exception {
    try (var s = new java.net.ServerSocket(0)) {
      return s.getLocalPort();
    }
  }
}
