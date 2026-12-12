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
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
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

/** Workbench v2 slice 5: receivers, signed at-least-once delivery, access key, secret rotation. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class MockriftWebhooksV2Tests {

  private static final String TOKEN = "webhook-v2-admin-token-0123456789";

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
    registry.add("mockrift.callbacks.allowed-hosts", () -> "127.0.0.1,localhost");
  }

  @Autowired Environment env;
  @Autowired JdbcTemplate jdbc;
  @Autowired dev.mockrift.mocks.MockListenerConfiguration.ListenerPortHolder listener;
  @Autowired dev.mockrift.mocks.Deliveries deliveries;
  @Autowired dev.mockrift.mocks.StateMachine machine;
  @Autowired dev.mockrift.mocks.MockService mockService;

  private final ObjectMapper mapper = new ObjectMapper();
  private final HttpClient http = HttpClient.newHttpClient();

  private HttpServer receiver;
  private final List<String[]> received = new CopyOnWriteArrayList<>();
  private final AtomicInteger failFirst = new AtomicInteger();

  @BeforeEach
  void startReceiver() throws Exception {
    received.clear();
    failFirst.set(0);
    receiver = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    receiver.createContext("/hook", ex -> {
      String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
      received.add(new String[] {body, ex.getRequestHeaders().getFirst("Mockrift-Signature"), ex.getRequestHeaders().getFirst("Mockrift-Timestamp"),
          ex.getRequestHeaders().getFirst("Mockrift-Event-Id"), ex.getRequestHeaders().getFirst("Mockrift-Attempt-Id")});
      int status = failFirst.getAndDecrement() > 0 ? 503 : 200;
      ex.sendResponseHeaders(status, -1);
      ex.close();
    });
    receiver.start();
  }

  @AfterEach
  void stopReceiver() {
    receiver.stop(0);
  }

  private String hookUrl() {
    return "http://127.0.0.1:" + receiver.getAddress().getPort() + "/hook";
  }

  private HttpResponse<String> mgmt(String method, String path, String body) throws Exception {
    HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + env.getProperty("local.server.port") + path)).header("Authorization", "Bearer " + TOKEN);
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

  private record Mock(String id, String slug, String secret) {}

  /** A mock with a transfers resource that emits transfer.completed immediately, and an optional receiver. */
  private Mock mockWithEvents(String name, String receiverUrl) throws Exception {
    JsonNode created = mapper.readTree(mgmt("POST", "/api/v1/mocks", "{\"name\":\"" + name + "\"}").body());
    String id = created.get("mock").get("id").asText();
    String rid = mapper.readTree(mgmt("POST", "/api/v1/mocks/" + id + "/items/resource", "{\"item\":{\"name\":\"transfers\",\"states\":[\"PROCESSING\",\"SUCCESS\"],"
        + "\"initialState\":\"PROCESSING\",\"stateChanges\":[{\"from\":\"PROCESSING\",\"to\":\"SUCCESS\",\"trigger\":{\"type\":\"after\",\"afterMs\":0},\"emits\":\"transfer.completed\"}]}}").body())
        .get("item").get("id").asText();
    HttpResponse<String> ep = mgmt("POST", "/api/v1/mocks/" + id + "/items/endpoint", "{\"item\":{\"method\":\"POST\",\"path\":\"/transfers\",\"data\":{\"action\":\"create\",\"resourceId\":\""
        + rid + "\",\"callbackFrom\":\"header\"},\"responses\":[{\"status\":202,\"body\":\"{{record}}\"}]}}");
    assertThat(ep.statusCode()).as(ep.body()).isEqualTo(201);
    if (receiverUrl != null) {
      HttpResponse<String> r = mgmt("PUT", "/api/v1/mocks/" + id, "{\"item\":{\"receivers\":[\"" + receiverUrl + "\"]}}");
      assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
    }
    return new Mock(id, created.get("mock").get("slug").asText(), created.get("signingSecret").asText());
  }

  private void settle() {
    machine.runDue(100);
    for (int i = 0; i < 5; i++) {
      deliveries.runOnce();
    }
  }

  @Test
  void anEventIsDeliveredToTheMockReceiverSignedWithAStableEventId() throws Exception {
    Mock m = mockWithEvents("Hooks", hookUrl());
    call("POST", m.slug(), "/transfers", "{}");
    settle();
    assertThat(received).hasSize(1);
    String[] r = received.get(0);
    JsonNode payload = mapper.readTree(r[0]);
    assertThat(payload.get("type").asText()).isEqualTo("transfer.completed");
    assertThat(payload.get("data").get("record").get("state").asText()).isEqualTo("SUCCESS");
    assertThat(r[1]).isEqualTo(dev.mockrift.outbound.CallbackSigner.compute(m.secret(), r[2], r[0]));
    assertThat(r[3]).isEqualTo(payload.get("id").asText());
    assertThat(r[4]).startsWith("att_");
    assertThat(jdbc.queryForObject("SELECT status FROM mock_delivery_jobs WHERE mock_id = ?::uuid", String.class, m.id())).isEqualTo("DONE");
  }

  @Test
  void aFailedAttemptIsRetriedWithTheSameEventIdAndANewAttemptId() throws Exception {
    Mock m = mockWithEvents("Retry", hookUrl());
    failFirst.set(2);
    call("POST", m.slug(), "/transfers", "{}");
    machine.runDue(100);
    for (int i = 0; i < 4; i++) {
      deliveries.runOnce();
      jdbc.update("UPDATE mock_delivery_jobs SET due_at = now() - interval '1 second' WHERE status = 'PENDING'");
    }
    assertThat(received).hasSize(3);
    assertThat(received.stream().map(a -> a[3]).distinct()).as("one event id").hasSize(1);
    assertThat(received.stream().map(a -> a[4]).distinct()).as("a new attempt id each time").hasSize(3);
    assertThat(jdbc.queryForObject("SELECT status FROM mock_delivery_jobs WHERE mock_id = ?::uuid", String.class, m.id())).isEqualTo("DONE");
    assertThat(jdbc.queryForList("SELECT outcome FROM mock_delivery_attempts a JOIN mock_delivery_jobs j ON j.id = a.job_id WHERE j.mock_id = ?::uuid ORDER BY a.started_at", String.class, m.id()))
        .containsExactly("RETRYABLE", "RETRYABLE", "SUCCESS");
  }

  @Test
  void aRecordCallbackUrlOverridesTheMockReceivers() throws Exception {
    Mock m = mockWithEvents("Override", "http://localhost:" + receiver.getAddress().getPort() + "/hook");
    call("POST", m.slug(), "/transfers", "{}", "Mockrift-Callback-Url", hookUrl());
    machine.runDue(100);
    deliveries.queuePending();
    assertThat(jdbc.queryForList("SELECT url FROM mock_delivery_jobs WHERE mock_id = ?::uuid", String.class, m.id())).containsExactly(hookUrl());
  }

  @Test
  void blockedHostsAreRefusedOnSaveOnRecordCreationAndAtDialTime() throws Exception {
    Mock m = mockWithEvents("Blocked", null);
    HttpResponse<String> save = mgmt("PUT", "/api/v1/mocks/" + m.id(), "{\"item\":{\"receivers\":[\"http://169.254.169.254/latest\",\"http://evil.example/x\"]}}");
    assertThat(save.statusCode()).isEqualTo(422);
    assertThat(save.body()).contains("receivers[0]").contains("never allowed").contains("receivers[1]").contains("evil.example is outside the hosts this server allows");
    assertThat(call("POST", m.slug(), "/transfers", "{}", "Mockrift-Callback-Url", "http://metadata.google.internal/x").statusCode()).isEqualTo(400);

    // a receiver that was fine when saved but whose host is no longer allowed is refused at dial time, with no request sent
    mgmt("PUT", "/api/v1/mocks/" + m.id(), "{\"item\":{\"receivers\":[\"" + hookUrl() + "\"]}}");
    call("POST", m.slug(), "/transfers", "{}");
    machine.runDue(100);
    deliveries.queuePending();
    jdbc.update("UPDATE mock_delivery_jobs SET url = 'http://evil.example/hook' WHERE mock_id = ?::uuid", m.id());
    deliveries.runOnce();
    assertThat(received).isEmpty();
    assertThat(jdbc.queryForObject("SELECT status || ':' || last_error_code FROM mock_delivery_jobs WHERE mock_id = ?::uuid", String.class, m.id())).isEqualTo("DEAD:BLOCKED");
    JsonNode shown = mapper.readTree(mgmt("GET", "/api/v1/mocks/" + m.id() + "/deliveries", null).body()).get("items").get(0);
    assertThat(shown.get("hostAllowed").asBoolean()).isFalse();
    assertThat(shown.get("lastError").asText()).isEqualTo("BLOCKED");
  }

  @Test
  void scenarioEffectsShapeDeliveryThroughTheSameDurablePath() throws Exception {
    Mock m = mockWithEvents("Effects", hookUrl());
    String rid = mapper.readTree(mgmt("GET", "/api/v1/mocks/" + m.id(), null).body()).get("resources").get(0).get("id").asText();
    mgmt("POST", "/api/v1/mocks/" + m.id() + "/items/scenario", "{\"item\":{\"name\":\"Twice\",\"effects\":[{\"kind\":\"webhook_duplicate\",\"target\":{\"resourceId\":\"" + rid + "\"},\"params\":{},\"pattern\":{\"type\":\"always\"}}]}}");
    mgmt("POST", "/api/v1/mocks/" + m.id() + "/items/scenario", "{\"item\":{\"name\":\"Silent\",\"effects\":[{\"kind\":\"webhook_drop\",\"target\":{\"resourceId\":\"" + rid + "\"},\"params\":{},\"pattern\":{\"type\":\"always\"}}]}}");
    call("POST", m.slug(), "/transfers", "{}", "Mockrift-Scenario", "twice");
    settle();
    assertThat(received).as("delivered once, then once more as a duplicate").hasSize(2);
    assertThat(received.stream().map(a -> a[3]).distinct()).hasSize(1);
    received.clear();
    call("POST", m.slug(), "/transfers", "{}", "Mockrift-Scenario", "silent");
    settle();
    assertThat(received).isEmpty();
    assertThat(jdbc.queryForObject("SELECT count(*) FROM mock_delivery_jobs WHERE mock_id = ?::uuid AND last_error_code = 'SUPPRESSED'", Integer.class, m.id())).isEqualTo(1);
  }

  private final java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.ConcurrentLinkedQueue<Integer>> script = new java.util.concurrent.ConcurrentHashMap<>();

  /** A receiver path that answers with scripted statuses (then 200) and records every hit. */
  private String scripted(String path, Integer... statuses) {
    script.put(path, new java.util.concurrent.ConcurrentLinkedQueue<>(java.util.List.of(statuses)));
    receiver.createContext(path, ex -> {
      String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
      received.add(new String[] {body, ex.getRequestHeaders().getFirst("Mockrift-Signature"), ex.getRequestHeaders().getFirst("Mockrift-Timestamp"),
          ex.getRequestHeaders().getFirst("Mockrift-Event-Id"), ex.getRequestHeaders().getFirst("Mockrift-Attempt-Id"), path});
      Integer next = script.get(path).poll();
      ex.sendResponseHeaders(next == null ? 200 : next, -1);
      ex.close();
    });
    return "http://127.0.0.1:" + receiver.getAddress().getPort() + path;
  }

  private long hitsAt(String path) {
    return received.stream().filter(r -> r.length > 5 && path.equals(r[5])).count();
  }

  private java.util.Map<String, Object> job(String mockId) {
    return jdbc.queryForMap("SELECT status, attempts, last_error_code, lease_owner = 'dead-worker' AS lease_owner_is_dead FROM mock_delivery_jobs WHERE mock_id = ?::uuid", mockId);
  }

  @Test
  void aTerminalStatusIsNeverRetriedAndARetryableOneStopsAtTheMaxAttempts() throws Exception {
    Mock terminal = mockWithEvents("Terminal", scripted("/terminal", 400));
    call("POST", terminal.slug(), "/transfers", "{}");
    settle();
    assertThat(job(terminal.id())).containsEntry("status", "DEAD").containsEntry("attempts", 1).containsEntry("last_error_code", "HTTP_400");

    Mock exhaust = mockWithEvents("Exhaust", scripted("/exhaust", 500, 500, 500, 500, 500, 500, 500, 500));
    jdbc.update("UPDATE mock_delivery_jobs SET max_attempts = 2 WHERE mock_id = ?::uuid", exhaust.id());
    call("POST", exhaust.slug(), "/transfers", "{}");
    machine.runDue(100);
    deliveries.queuePending();
    jdbc.update("UPDATE mock_delivery_jobs SET max_attempts = 2 WHERE mock_id = ?::uuid", exhaust.id());
    for (int i = 0; i < 4; i++) {
      deliveries.runOnce();
      jdbc.update("UPDATE mock_delivery_jobs SET due_at = now() - interval '1 second' WHERE status = 'PENDING' AND mock_id = ?::uuid", exhaust.id());
    }
    assertThat(job(exhaust.id())).containsEntry("status", "DEAD").containsEntry("attempts", 2);
    assertThat(hitsAt("/exhaust")).isEqualTo(2);
  }

  @Test
  void aCrashedWorkersExpiredLeaseIsRecoveredAndDeliveredOnce() throws Exception {
    Mock m = mockWithEvents("Crash", hookUrl());
    call("POST", m.slug(), "/transfers", "{}");
    machine.runDue(100);
    deliveries.queuePending();
    // a worker claimed the job, then died before calling the receiver
    jdbc.update("UPDATE mock_delivery_jobs SET status = 'LEASED', lease_owner = 'dead-worker', attempts = 1, lease_until = now() + interval '30 seconds' WHERE mock_id = ?::uuid", m.id());
    deliveries.runOnce(); // other tests' jobs may be claimable; this mock's job must not be
    assertThat(received).as("the lease is still live, so nothing was sent for it").isEmpty();
    assertThat(job(m.id())).containsEntry("status", "LEASED").containsEntry("lease_owner_is_dead", true);
    jdbc.update("UPDATE mock_delivery_jobs SET lease_until = now() - interval '1 second' WHERE mock_id = ?::uuid", m.id());
    deliveries.runOnce();
    assertThat(received).hasSize(1);
    assertThat(job(m.id())).containsEntry("status", "DONE").containsEntry("attempts", 2);
  }

  @Test
  void aJobThatKeepsExpiringIsDeadAndNotLooped() throws Exception {
    Mock m = mockWithEvents("Poison", hookUrl());
    call("POST", m.slug(), "/transfers", "{}");
    machine.runDue(100);
    deliveries.queuePending();
    jdbc.update("UPDATE mock_delivery_jobs SET status = 'LEASED', lease_owner = 'dead-worker', attempts = max_attempts, lease_until = now() - interval '1 second' WHERE mock_id = ?::uuid", m.id());
    assertThat(deliveries.runOnce()).isZero();
    assertThat(job(m.id())).containsEntry("status", "DEAD").containsEntry("last_error_code", "LEASE_EXPIRED");
    assertThat(received).isEmpty();
  }

  @Test
  void parallelWorkersNeverDoubleClaimAJob() throws Exception {
    Mock m = mockWithEvents("Parallel", hookUrl());
    int jobs = 30;
    for (int i = 0; i < jobs; i++) {
      call("POST", m.slug(), "/transfers", "{}");
    }
    machine.runDue(1000);
    deliveries.queuePending();
    assertThat(jdbc.queryForObject("SELECT count(*) FROM mock_delivery_jobs WHERE mock_id = ?::uuid AND status = 'PENDING'", Integer.class, m.id())).isEqualTo(jobs);

    int threads = 8;
    java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
    java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(threads);
    try {
      List<java.util.concurrent.Future<Integer>> futures = new java.util.ArrayList<>();
      for (int i = 0; i < threads; i++) {
        futures.add(pool.submit(() -> {
          start.await();
          int claimed = 0;
          int n;
          while ((n = deliveries.runOnce()) > 0) {
            claimed += n;
          }
          return claimed;
        }));
      }
      start.countDown();
      int total = 0;
      for (java.util.concurrent.Future<Integer> f : futures) {
        total += f.get();
      }
      assertThat(total).isEqualTo(jobs);
    } finally {
      pool.shutdownNow();
    }
    assertThat(received).hasSize(jobs);
    assertThat(received.stream().map(a -> a[3]).distinct()).as("one delivery per event").hasSize(jobs);
    assertThat(jdbc.queryForObject("SELECT count(*) FROM mock_delivery_jobs WHERE mock_id = ?::uuid AND status = 'DONE' AND attempts = 1", Integer.class, m.id())).isEqualTo(jobs);
  }

  @Test
  void aPendingJobSurvivesAndAnyWorkerDeliversItAfterwards() throws Exception {
    Mock m = mockWithEvents("Restart", hookUrl());
    call("POST", m.slug(), "/transfers", "{}");
    machine.runDue(100);
    deliveries.queuePending();
    assertThat(received).as("nothing was sent yet").isEmpty();
    assertThat(job(m.id())).containsEntry("status", "PENDING");
    // the job and its event are rows, not memory: a fresh worker (here, the next call) picks it up
    assertThat(deliveries.runOnce()).isEqualTo(1);
    assertThat(received).hasSize(1);
    assertThat(job(m.id())).containsEntry("status", "DONE");
  }

  @Test
  void rotatingTheSecretShowsItOnceStoresItEncryptedAndChangesTheSignature() throws Exception {
    Mock m = mockWithEvents("Rotate", hookUrl());
    String rotated = mapper.readTree(mgmt("POST", "/api/v1/mocks/" + m.id() + "/signing-secret/rotate", null).body()).get("signingSecret").asText();
    assertThat(rotated).startsWith("whsec_").isNotEqualTo(m.secret());
    assertThat(mgmt("GET", "/api/v1/mocks/" + m.id() + "/overview", null).body()).doesNotContain(rotated).doesNotContain(m.secret());
    assertThat(jdbc.queryForObject("SELECT signing_secret_enc FROM mocks WHERE id = ?::uuid", String.class, m.id())).startsWith("v2:").doesNotContain(rotated);
    call("POST", m.slug(), "/transfers", "{}");
    settle();
    String[] r = received.get(0);
    assertThat(r[1]).isEqualTo(dev.mockrift.outbound.CallbackSigner.compute(rotated, r[2], r[0]));
    assertThat(r[1]).isNotEqualTo(dev.mockrift.outbound.CallbackSigner.compute(m.secret(), r[2], r[0]));
    assertThat(jdbc.queryForList("SELECT details::text FROM activity", String.class)).noneMatch(d -> d.contains(rotated) || d.contains(m.secret()));
    JsonNode detail = mapper.readTree(mgmt("GET", "/api/v1/mocks/" + m.id() + "/deliveries/" + mapper.readTree(r[0]).get("id").asText(), null).body());
    assertThat(detail.get("attempts")).hasSize(1);
    assertThat(detail.get("attempts").get(0).get("signature").asText()).startsWith("v1=");
  }

  @Test
  void theAccessKeyIsIssuedOnceStoredAsAHashAndEnforcedOnTheListener() throws Exception {
    Mock m = mockWithEvents("Keyed", null);
    JsonNode on = mapper.readTree(mgmt("PUT", "/api/v1/mocks/" + m.id() + "/access-key", "{\"require\":true}").body());
    String key = on.get("accessKey").asText();
    assertThat(jdbc.queryForObject("SELECT access_key_hash FROM mocks WHERE id = ?::uuid", String.class, m.id())).isEqualTo(dev.mockrift.mocks.CallService.hash(key)).isNotEqualTo(key);
    assertThat(call("POST", m.slug(), "/transfers", "{}").statusCode()).isEqualTo(401);
    assertThat(call("POST", m.slug(), "/transfers", "{}", "Mockrift-Key", key).statusCode()).isEqualTo(202);
    JsonNode again = mapper.readTree(mgmt("PUT", "/api/v1/mocks/" + m.id() + "/access-key", "{\"require\":true}").body());
    assertThat(again.has("accessKey")).as("an existing key is not shown again").isFalse();
    String rotated = mapper.readTree(mgmt("PUT", "/api/v1/mocks/" + m.id() + "/access-key", "{\"require\":true,\"rotate\":true}").body()).get("accessKey").asText();
    assertThat(call("POST", m.slug(), "/transfers", "{}", "Mockrift-Key", key).statusCode()).isEqualTo(401);
    assertThat(call("POST", m.slug(), "/transfers", "{}", "Mockrift-Key", rotated).statusCode()).isEqualTo(202);
    mgmt("PUT", "/api/v1/mocks/" + m.id() + "/access-key", "{\"require\":false}");
    assertThat(call("POST", m.slug(), "/transfers", "{}").statusCode()).isEqualTo(202);
    assertThat(jdbc.queryForList("SELECT details::text FROM activity", String.class)).noneMatch(d -> d.contains(key) || d.contains(rotated));
  }
}
