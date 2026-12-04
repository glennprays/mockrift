package dev.mockrift;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import dev.mockrift.simulation.delivery.DeliveryWorker;
import dev.mockrift.simulation.state.TransitionWorker;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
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

/** P2-03 acceptance (ADR-0009): fault profiles, seeds, reset and duplicate callbacks. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class MockriftFaultTests {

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
    registry.add("mockrift.callbacks.allowed-hosts", () -> "localhost,127.0.0.1");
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

  static HttpServer receiver;
  static int receiverPort;
  static final List<Received> received = Collections.synchronizedList(new ArrayList<>());
  static final ConcurrentLinkedQueue<Integer> script = new ConcurrentLinkedQueue<>();

  @BeforeAll
  static void startReceiver() throws Exception {
    receiver = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    receiver.createContext("/", exchange -> {
      Map<String, String> headers = new java.util.concurrent.ConcurrentHashMap<>();
      exchange.getRequestHeaders().forEach((k, v) -> headers.put(k.toLowerCase(), v.get(0)));
      String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
      received.add(new Received(exchange.getRequestURI().getPath(), headers, body));
      Integer status = script.poll();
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
  @Autowired TransitionWorker transitionWorker;
  @Autowired DeliveryWorker deliveryWorker;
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

  // --- helpers ---

  private static final String CREATE_ENTITY = """
      "entities":[{"type":"transfer","states":["PROCESSING","SUCCESS"],"initialState":"PROCESSING",
        "transitions":[{"from":"PROCESSING","to":"SUCCESS","afterMs":1000%s}]}]""";

  private String createDef(String faults) {
    return "{\"schemaVersion\":\"0.3\",\"name\":\"f\"," + CREATE_ENTITY.formatted("")
        + ",\"endpoints\":[{\"method\":\"POST\",\"path\":\"/transfers\",\"entity\":{\"type\":\"transfer\",\"action\":\"create\"},"
        + "\"faults\":" + faults + ",\"response\":{\"status\":202,\"bodyJson\":{\"transferId\":\"{{instance.key}}\"}}}]}";
  }

  private String readDef(String faults) {
    return "{\"schemaVersion\":\"0.3\",\"name\":\"f\",\"endpoints\":[{\"method\":\"GET\",\"path\":\"/ping\","
        + (faults.equals("{}") ? "" : "\"faults\":" + faults + ",") + "\"response\":{\"status\":200,\"body\":\"ok\"}}]}";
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

  private UUID createSandbox(String slug) throws Exception {
    return UUID.fromString(json(mgmt("POST", "/api/v1/sandboxes", "{\"name\":\"S\",\"slug\":\"" + slug + "\"}").body())
        .get("id").asText());
  }

  private UUID publish(String slug, String definition) throws Exception {
    UUID id = createSandbox(slug);
    mgmt("PUT", "/api/v1/sandboxes/" + id + "/callback-signing-secret", "{\"secret\":\"test-signing-secret\"}");
    mgmt("POST", "/api/v1/sandboxes/" + id + "/drafts", "{}");
    String etag = mgmt("GET", "/api/v1/sandboxes/" + id + "/revisions/1", null)
        .headers().firstValue("ETag").orElseThrow().replace("\"", "");
    assertThat(mgmt("PUT", "/api/v1/sandboxes/" + id + "/drafts/1", definition, "If-Match", etag).statusCode())
        .isEqualTo(200);
    HttpResponse<String> published = mgmt("POST", "/api/v1/sandboxes/" + id + "/drafts/1/publish", null);
    assertThat(published.statusCode()).as(published.body()).isEqualTo(200);
    return id;
  }

  private String listener(String path) {
    return "http://127.0.0.1:" + listenerPortHolder.port() + path;
  }

  private HttpResponse<String> call(String method, String path) throws Exception {
    return http.send(HttpRequest.newBuilder(URI.create(listener(path)))
        .method(method, method.equals("POST") ? HttpRequest.BodyPublishers.ofString("{}") : HttpRequest.BodyPublishers.noBody())
        .build(), HttpResponse.BodyHandlers.ofString());
  }

  private long instances(UUID sandboxId) {
    return jdbc.queryForObject("SELECT coalesce(sum(r.instance_count), 0) FROM simulation_runs r WHERE r.sandbox_id = ? AND r.status = 'ACTIVE'",
        Long.class, sandboxId);
  }

  private List<Integer> statuses(String path, int n) throws Exception {
    List<Integer> out = new ArrayList<>();
    for (int i = 0; i < n; i++) {
      out.add(call("GET", path).statusCode());
    }
    return out;
  }

  private static final String SEQ_503 = "{\"mode\":\"sequence\",\"steps\":[{\"kind\":\"status\",\"status\":503,\"retryAfterSeconds\":1}]}";

  // --- tests ---

  @Test
  void sequenceTransient503ThenNormal() throws Exception {
    UUID id = publish("f-seq", createDef(SEQ_503));
    HttpResponse<String> first = call("POST", "/s/f-seq/transfers");
    assertThat(first.statusCode()).isEqualTo(503);
    assertThat(json(first.body()).at("/error/code").asText()).isEqualTo("SIMULATED_FAULT");
    assertThat(first.headers().firstValue("Retry-After")).contains("1");
    assertThat(instances(id)).isZero();
    assertThat(call("POST", "/s/f-seq/transfers").statusCode()).isEqualTo(202);
    assertThat(instances(id)).isEqualTo(1);
  }

  @Test
  void sequenceRepeatCycles() throws Exception {
    publish("f-rep", readDef("{\"mode\":\"sequence\",\"repeat\":true,\"steps\":[{\"kind\":\"status\",\"status\":500},{\"kind\":\"none\"}]}"));
    assertThat(statuses("/s/f-rep/ping", 4)).containsExactly(500, 200, 500, 200);
  }

  @Test
  void timeoutCommitsCreate() throws Exception {
    UUID id = publish("f-timeout", createDef("{\"mode\":\"sequence\",\"steps\":[{\"kind\":\"timeout\",\"delayMs\":3000,\"commit\":true}]}"));
    HttpRequest req = HttpRequest.newBuilder(URI.create(listener("/s/f-timeout/transfers")))
        .timeout(Duration.ofMillis(1000)).POST(HttpRequest.BodyPublishers.ofString("{}")).build();
    assertThatThrownBy(() -> http.send(req, HttpResponse.BodyHandlers.ofString()))
        .isInstanceOf(HttpTimeoutException.class);
    String key = null;
    for (int i = 0; i < 40 && key == null; i++) {
      List<String> keys = jdbc.queryForList("SELECT i.entity_key FROM simulation_instances i JOIN simulation_runs r ON r.id = i.run_id WHERE r.sandbox_id = ?",
          String.class, id);
      key = keys.isEmpty() ? null : keys.get(0);
      if (key == null) Thread.sleep(100);
    }
    assertThat(key).isNotNull();
    assertThat(instances(id)).isEqualTo(1);
  }

  @Test
  void connectionResetWithoutCommitCreatesNothing() throws Exception {
    UUID id = publish("f-reset-net", createDef("{\"mode\":\"sequence\",\"steps\":[{\"kind\":\"connection_reset\"}]}"));
    assertThatThrownBy(() -> call("POST", "/s/f-reset-net/transfers")).isInstanceOf(IOException.class);
    assertThat(instances(id)).isZero();
  }

  @Test
  void probabilityIsReproducibleForASeed() throws Exception {
    UUID id = publish("f-prob", readDef("{\"mode\":\"probability\",\"steps\":[{\"kind\":\"none\",\"weight\":1},{\"kind\":\"status\",\"status\":500,\"weight\":1}]}"));
    String base = "/api/v1/sandboxes/" + id + "/runs/reset";
    assertThat(mgmt("POST", base, "{\"seed\":42}").statusCode()).isEqualTo(200);
    List<Integer> a = statuses("/s/f-prob/ping", 20);
    mgmt("POST", base, "{\"seed\":42}");
    List<Integer> b = statuses("/s/f-prob/ping", 20);
    mgmt("POST", base, "{\"seed\":43}");
    List<Integer> c = statuses("/s/f-prob/ping", 20);
    assertThat(b).isEqualTo(a);
    assertThat(c).isNotEqualTo(a);
    assertThat(a).contains(200, 500);
  }

  @Test
  void resetStartsCleanRunKeepsHistory() throws Exception {
    UUID id = publish("f-clean", "{\"schemaVersion\":\"0.3\",\"name\":\"f\",\"webhooks\":[{\"name\":\"main\",\"url\":\"http://localhost:"
        + receiverPort + "/hook\"}]," + CREATE_ENTITY.formatted(",\"emits\":{\"webhook\":\"main\",\"eventType\":\"transfer.completed\"}")
        + ",\"endpoints\":[{\"method\":\"POST\",\"path\":\"/transfers\",\"entity\":{\"type\":\"transfer\",\"action\":\"create\"},"
        + "\"faults\":" + SEQ_503 + ",\"response\":{\"status\":202,\"bodyJson\":{\"transferId\":\"{{instance.key}}\"}}},"
        + "{\"method\":\"GET\",\"path\":\"/transfers/{id}\",\"entity\":{\"type\":\"transfer\",\"action\":\"read\",\"keyPathParam\":\"id\"},"
        + "\"response\":{\"status\":200,\"bodyJson\":{\"state\":\"{{instance.state}}\"}}}]}");
    call("POST", "/s/f-clean/transfers"); // 503
    String k1 = json(call("POST", "/s/f-clean/transfers").body()).get("transferId").asText();
    String k2 = json(call("POST", "/s/f-clean/transfers").body()).get("transferId").asText();
    UUID oldRun = jdbc.queryForObject("SELECT id FROM simulation_runs WHERE sandbox_id = ? AND status = 'ACTIVE'", UUID.class, id);
    clock.advance(Duration.ofSeconds(1));
    transitionWorker.runOnce();
    assertThat(jdbc.queryForObject("SELECT count(*) FROM delivery_jobs WHERE status = 'PENDING'", Long.class)).isGreaterThan(0);

    HttpResponse<String> res = mgmt("POST", "/api/v1/sandboxes/" + id + "/runs/reset", null);
    assertThat(res.statusCode()).as(res.body()).isEqualTo(200);
    JsonNode run = json(res.body());
    assertThat(run.get("resetFrom").asText()).isEqualTo(oldRun.toString());
    assertThat(jdbc.queryForObject("SELECT status FROM simulation_runs WHERE id = ?", String.class, oldRun)).isEqualTo("ENDED");
    assertThat(call("GET", "/s/f-clean/transfers/" + k1).statusCode()).isEqualTo(404);
    assertThat(jdbc.queryForObject("SELECT count(*) FROM simulation_instances WHERE run_id = ?", Long.class, oldRun)).isEqualTo(2);
    assertThat(jdbc.queryForObject("SELECT count(*) FROM delivery_jobs WHERE status = 'PENDING'", Long.class)).isZero();
    assertThat(jdbc.queryForObject("SELECT count(*) FROM delivery_jobs WHERE status = 'CANCELLED'", Long.class)).isGreaterThan(0);
    assertThat(k2).isNotEmpty();
    assertThat(json(mgmt("GET", "/api/v1/sandboxes/" + id + "/runs/active", null).body()).get("id").asText())
        .isEqualTo(run.get("id").asText());
    assertThat(call("POST", "/s/f-clean/transfers").statusCode()).isEqualTo(503); // counter restarted
  }

  @Test
  void resetValidation() throws Exception {
    assertThat(mgmt("POST", "/api/v1/sandboxes/" + UUID.randomUUID() + "/runs/reset", null).statusCode()).isEqualTo(404);
    UUID archived = createSandbox("f-arch");
    mgmt("POST", "/api/v1/sandboxes/" + archived + "/archive", null);
    HttpResponse<String> r = mgmt("POST", "/api/v1/sandboxes/" + archived + "/runs/reset", null);
    assertThat(r.statusCode()).isEqualTo(409);
    assertThat(json(r.body()).at("/error/code").asText()).isEqualTo("SANDBOX_ARCHIVED");
    UUID live = publish("f-neg", readDef("{\"mode\":\"sequence\",\"steps\":[{\"kind\":\"none\"}]}"));
    assertThat(mgmt("POST", "/api/v1/sandboxes/" + live + "/runs/reset", "{\"seed\":-1}").statusCode()).isEqualTo(400);
    UUID unpublished = createSandbox("f-unpub");
    HttpResponse<String> n = mgmt("POST", "/api/v1/sandboxes/" + unpublished + "/runs/reset", null);
    assertThat(n.statusCode()).isEqualTo(409);
    assertThat(json(n.body()).at("/error/code").asText()).isEqualTo("NO_ACTIVE_RUN");
    assertThat(mgmt("GET", "/api/v1/sandboxes/" + unpublished + "/runs/active", null).statusCode()).isEqualTo(404);
  }

  private String hookDef(int duplicates, String slugPath) {
    return "{\"schemaVersion\":\"0.3\",\"name\":\"d\",\"webhooks\":[{\"name\":\"main\",\"url\":\"http://localhost:" + receiverPort
        + slugPath + "\",\"duplicates\":" + duplicates + ",\"retry\":{\"maxAttempts\":3,\"initialDelayMs\":100,\"maxDelayMs\":200,\"timeoutMs\":1000}}],"
        + CREATE_ENTITY.formatted(",\"emits\":{\"webhook\":\"main\",\"eventType\":\"transfer.completed\"}")
        + ",\"endpoints\":[{\"method\":\"POST\",\"path\":\"/transfers\",\"entity\":{\"type\":\"transfer\",\"action\":\"create\"},"
        + "\"response\":{\"status\":202,\"bodyJson\":{\"transferId\":\"{{instance.key}}\"}}}]}";
  }

  @Test
  void duplicateCallbackSameEventNewAttempt() throws Exception {
    publish("f-dup", hookDef(2, "/dup"));
    call("POST", "/s/f-dup/transfers");
    clock.advance(Duration.ofSeconds(1));
    transitionWorker.runOnce();
    for (int i = 0; i < 4; i++) {
      deliveryWorker.runOnce();
    }
    List<Received> got;
    synchronized (received) {
      got = received.stream().filter(r -> r.path().equals("/dup")).toList();
    }
    assertThat(got).hasSize(3);
    assertThat(got.stream().map(r -> r.headers().get("mockrift-event-id")).distinct()).hasSize(1);
    assertThat(got.stream().map(r -> r.headers().get("mockrift-attempt-id")).distinct()).hasSize(3);
    Map<String, Object> job = jdbc.queryForMap("SELECT * FROM delivery_jobs WHERE url LIKE '%/dup'");
    assertThat(job).containsEntry("status", "DONE").containsEntry("duplicates_sent", 2);
  }

  @Test
  void failedDuplicateDoesNotKillDelivery() throws Exception {
    publish("f-dupfail", hookDef(1, "/dupfail"));
    script.add(200);
    script.add(500);
    call("POST", "/s/f-dupfail/transfers");
    clock.advance(Duration.ofSeconds(1));
    transitionWorker.runOnce();
    for (int i = 0; i < 3; i++) {
      deliveryWorker.runOnce();
    }
    Map<String, Object> job = jdbc.queryForMap("SELECT * FROM delivery_jobs WHERE url LIKE '%/dupfail'");
    assertThat(job).containsEntry("status", "DONE").containsEntry("last_error_code", "HTTP_500");
  }

  @Test
  void faultsShowInRequestLog() throws Exception {
    UUID id = publish("f-log", readDef("{\"mode\":\"sequence\",\"steps\":[{\"kind\":\"status\",\"status\":503}]}"));
    assertThat(call("GET", "/s/f-log/ping").statusCode()).isEqualTo(503);
    JsonNode items = json(mgmt("GET", "/api/v1/sandboxes/" + id + "/requests", null).body()).get("items");
    assertThat(items.get(0).at("/response/fault").asText()).isEqualTo("status");
  }

  // --- runtime fault switches (ADR-0013) ---

  private JsonNode createFault(UUID id, String body) throws Exception {
    HttpResponse<String> r = mgmt("POST", "/api/v1/sandboxes/" + id + "/faults", body);
    assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
    return json(r.body());
  }

  private void setFault(String faultId, boolean on, Integer autoOffMinutes) throws Exception {
    HttpResponse<String> r = mgmt("PUT", "/api/v1/faults/" + faultId,
        "{\"on\":" + on + (autoOffMinutes == null ? "" : ",\"autoOffMinutes\":" + autoOffMinutes) + "}");
    assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
  }

  @Test
  void runtimeSwitchTakesEffectWithoutPublishAndTurnsOff() throws Exception {
    UUID id = publish("f-rt", readDef("{}"));
    assertThat(call("GET", "/s/f-rt/ping").statusCode()).isEqualTo(200);
    JsonNode fault = createFault(id, "{\"kind\":\"status\",\"rule\":\"every_nth\",\"n\":1,\"statusCode\":503}");
    assertThat(call("GET", "/s/f-rt/ping").statusCode()).as("created switches are off").isEqualTo(200);

    setFault(fault.get("id").asText(), true, null);
    assertThat(call("GET", "/s/f-rt/ping").statusCode()).isEqualTo(503);
    assertThat(mgmt("GET", "/api/v1/sandboxes/" + id + "/runs/active", null).statusCode()).isEqualTo(200);

    setFault(fault.get("id").asText(), false, null);
    assertThat(call("GET", "/s/f-rt/ping").statusCode()).isEqualTo(200);
    assertThat(mgmt("GET", "/api/v1/sandboxes/" + id + "/revisions", null).body()).doesNotContain("\"revision\":2");
  }

  @Test
  void runtimeSwitchAutoOffsAfterItsWindow() throws Exception {
    UUID id = publish("f-auto", readDef("{}"));
    JsonNode fault = createFault(id, "{\"kind\":\"status\",\"rule\":\"every_nth\",\"n\":1,\"statusCode\":502}");
    setFault(fault.get("id").asText(), true, 5);
    assertThat(call("GET", "/s/f-auto/ping").statusCode()).isEqualTo(502);
    clock.advance(Duration.ofMinutes(6));
    Thread.sleep(700); // outlasts the short switch cache
    assertThat(call("GET", "/s/f-auto/ping").statusCode()).isEqualTo(200);
  }

  @Test
  void runtimeDuplicateAndSuppressActOnDeliveries() throws Exception {
    UUID dup = publish("f-rtdup", hookDef(0, "/rtdup"));
    JsonNode d = createFault(dup, "{\"kind\":\"duplicate\",\"rule\":\"every_nth\",\"n\":1}");
    setFault(d.get("id").asText(), true, null);
    call("POST", "/s/f-rtdup/transfers");
    clock.advance(Duration.ofSeconds(1));
    transitionWorker.runOnce();
    for (int i = 0; i < 4; i++) {
      deliveryWorker.runOnce();
    }
    synchronized (received) {
      assertThat(received.stream().filter(r -> r.path().equals("/rtdup")).count()).isEqualTo(2);
    }

    UUID sup = publish("f-rtsup", hookDef(0, "/rtsup"));
    JsonNode x = createFault(sup, "{\"kind\":\"suppress_delivery\",\"rule\":\"every_nth\",\"n\":1}");
    setFault(x.get("id").asText(), true, null);
    call("POST", "/s/f-rtsup/transfers");
    clock.advance(Duration.ofSeconds(1));
    transitionWorker.runOnce();
    for (int i = 0; i < 3; i++) {
      deliveryWorker.runOnce();
    }
    synchronized (received) {
      assertThat(received.stream().filter(r -> r.path().equals("/rtsup"))).isEmpty();
    }
    assertThat(jdbc.queryForMap("SELECT * FROM delivery_jobs WHERE url LIKE '%/rtsup'")).containsEntry("status", "DEAD").containsEntry("last_error_code", "SUPPRESSED_BY_FAULT");
  }

  @Test
  void webhookBeforeResponseIsRefusedWhereItCannotApply() throws Exception {
    UUID id = publish("f-wbr", hookDef(0, "/wbr")); // first transition waits 1000 ms: not immediate
    HttpResponse<String> r = mgmt("POST", "/api/v1/sandboxes/" + id + "/faults",
        "{\"kind\":\"webhook_before_response\",\"rule\":\"every_nth\",\"n\":1}");
    assertThat(r.statusCode()).isEqualTo(409);
    assertThat(r.body()).contains("FAULT_NOT_APPLICABLE");
  }

  // --- traffic read model ---

  @Test
  void trafficFeedMergesCallsStateChangesAndWebhooksNewestFirst() throws Exception {
    UUID id = publish("f-feed", hookDef(0, "/feed"));
    call("POST", "/s/f-feed/transfers");
    call("GET", "/s/f-feed/not-a-route");
    clock.advance(Duration.ofSeconds(1));
    transitionWorker.runOnce();
    deliveryWorker.runOnce();

    JsonNode all = json(mgmt("GET", "/api/v1/traffic?mockId=" + id, null).body());
    List<String> kinds = new ArrayList<>();
    all.get("items").forEach(r -> kinds.add(r.get("kind").asText()));
    assertThat(kinds).contains("call", "state", "webhook");
    assertThat(all.get("items").get(0).get("mockSlug").asText()).isEqualTo("f-feed");

    JsonNode hooks = json(mgmt("GET", "/api/v1/traffic?mockId=" + id + "&kind=webhook", null).body());
    assertThat(hooks.get("items")).hasSize(1);
    assertThat(hooks.get("items").get(0).get("state").asText()).isEqualTo("DONE");

    JsonNode unmatched = json(mgmt("GET", "/api/v1/traffic?mockId=" + id + "&unmatched=true", null).body());
    assertThat(unmatched.get("items")).hasSize(1);
    assertThat(unmatched.get("items").get(0).get("matched").asBoolean()).isFalse();
  }

  @Test
  void unmatchedCallExplainsItselfAndWebhookAttemptsCarrySignatureHeaders() throws Exception {
    UUID id = publish("f-detail", hookDef(0, "/detail"));
    call("GET", "/s/f-detail/transfers"); // wrong method for the only endpoint
    JsonNode miss = json(mgmt("GET", "/api/v1/traffic?mockId=" + id + "&unmatched=true", null).body()).get("items").get(0);
    JsonNode why = json(mgmt("GET", "/api/v1/sandboxes/" + id + "/requests/" + miss.get("key").asText() + "/explanation", null).body());
    assertThat(why.get("matched").asBoolean()).isFalse();
    assertThat(why.get("closestEndpoint").asText()).isEqualTo("POST /transfers");
    assertThat(why.get("reasons").get(0).asText()).contains("answers POST").contains("was GET");

    call("POST", "/s/f-detail/transfers");
    clock.advance(Duration.ofSeconds(1));
    transitionWorker.runOnce();
    deliveryWorker.runOnce();
    JsonNode hook = json(mgmt("GET", "/api/v1/traffic?mockId=" + id + "&kind=webhook", null).body()).get("items").get(0);
    JsonNode attempts = json(mgmt("GET", "/api/v1/sandboxes/" + id + "/deliveries/" + hook.get("key").asText() + "/attempts", null).body());
    JsonNode headers = attempts.get("items").get(0).get("headers");
    assertThat(headers.get("Mockrift-Signature").asText()).startsWith("v1=");
    String sent;
    synchronized (received) {
      sent = received.stream().filter(r -> r.path().equals("/detail")).findFirst().orElseThrow().headers().get("mockrift-signature");
    }
    assertThat(headers.get("Mockrift-Signature").asText()).isEqualTo(sent);

    assertThat(mgmt("GET", "/api/v1/sandboxes/" + id + "/deliveries/evt_missing/attempts", null).statusCode()).isEqualTo(404);
  }

  @Test
  void receiversListsTheOperatorAllowlist() throws Exception {
    JsonNode hosts = json(mgmt("GET", "/api/v1/receivers", null).body()).get("allowedHosts");
    List<String> names = new ArrayList<>();
    hosts.forEach(h -> names.add(h.asText()));
    assertThat(names).contains("localhost", "127.0.0.1");
  }
}
