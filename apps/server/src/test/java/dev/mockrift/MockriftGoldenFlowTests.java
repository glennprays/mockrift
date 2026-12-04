package dev.mockrift;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpServer;
import dev.mockrift.simulation.delivery.CallbackSigner;
import dev.mockrift.simulation.infrastructure.MockListenerConfiguration;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicReference;
import org.awaitility.Awaitility;
import org.awaitility.core.ConditionFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * P4-01: the real payment example, end to end, across faults, a duplicate webhook, a timeout that
 * commits, a genuine application restart and a reset. Deliberately not a {@code @SpringBootTest}:
 * the cached test context cannot be stopped and started again.
 */
@Testcontainers
class MockriftGoldenFlowTests {

  static final String SECRET = "golden-signing-secret";
  static final String SLUG = "golden";
  static final String PROMPT = "Create a payment API with POST /transfers and GET /transfers/{id}. Transfers start "
      + "PROCESSING, become SUCCESS after 10 seconds. Send a webhook when completed. Include timeout and duplicate "
      + "callback scenarios.";

  @Container
  static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:18-alpine");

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

  static final MutableClock CLOCK = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));

  record Received(String path, Map<String, String> headers, String body) {}

  static HttpServer receiver;
  static int receiverPort;
  static final List<Received> received = Collections.synchronizedList(new ArrayList<>());
  static final ConcurrentLinkedQueue<Integer> script = new ConcurrentLinkedQueue<>();

  static HttpServer aiProvider;
  static int aiPort;

  static final ObjectMapper mapper = new ObjectMapper();
  static final HttpClient http = HttpClient.newHttpClient();

  @BeforeAll
  static void startServers() throws Exception {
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

    byte[] aiBody = chatBody(example("scenario.json")).getBytes(StandardCharsets.UTF_8);
    aiProvider = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    aiProvider.createContext("/v1/models", exchange -> {
      exchange.getRequestBody().readAllBytes();
      byte[] models = "{\"data\":[{\"id\":\"test-model\"}]}".getBytes(StandardCharsets.UTF_8);
      exchange.getResponseHeaders().add("Content-Type", "application/json");
      exchange.sendResponseHeaders(200, models.length);
      exchange.getResponseBody().write(models);
      exchange.close();
    });
    aiProvider.createContext("/v1/chat/completions", exchange -> {
      exchange.getRequestBody().readAllBytes();
      exchange.getResponseHeaders().add("Content-Type", "application/json");
      exchange.sendResponseHeaders(200, aiBody.length);
      exchange.getResponseBody().write(aiBody);
      exchange.close();
    });
    aiProvider.start();
    aiPort = aiProvider.getAddress().getPort();
  }

  @AfterAll
  static void stopServers() {
    receiver.stop(0);
    aiProvider.stop(0);
  }

  private static String chatBody(String content) throws Exception {
    return "{\"id\":\"c1\",\"object\":\"chat.completion\",\"created\":1,\"model\":\"test-model\",\"choices\":[{\"index\":0,"
        + "\"message\":{\"role\":\"assistant\",\"content\":" + mapper.writeValueAsString(content)
        + "},\"finish_reason\":\"stop\"}],\"usage\":{\"prompt_tokens\":1,\"completion_tokens\":1,\"total_tokens\":2}}";
  }

  /** The example file with its fixed webhook port swapped for the receiver's. */
  private static String example(String file) throws Exception {
    return Files.readString(Path.of("../../examples/payment-provider/" + file))
        .replace("http://localhost:9000", "http://localhost:" + receiverPort);
  }

  // --- application lifecycle ---------------------------------------------------------

  private ConfigurableApplicationContext ctx;
  private int mgmtPort;
  private int listenerPort;
  private String sandboxId;

  private void start() {
    ctx = new SpringApplicationBuilder(MockriftApplication.class)
        .initializers(c -> ((GenericApplicationContext) c).registerBean(
            "goldenClock", Clock.class, () -> CLOCK, bd -> bd.setPrimary(true)))
        // command-line args outrank application.yml; builder.properties() would not
        .run(
            "--spring.datasource.url=" + postgres.getJdbcUrl(),
            "--spring.datasource.username=" + postgres.getUsername(),
            "--spring.datasource.password=" + postgres.getPassword(),
            "--server.port=0",
            "--mockrift.mock-listener.port=0",
            "--mockrift.callbacks.allowed-hosts=localhost",
            "--mockrift.security.secret-key=" + Base64.getEncoder().encodeToString(new byte[32]),
            "--mockrift.simulation.worker.poll-interval-ms=100",
            "--mockrift.callbacks.worker.poll-interval-ms=100");
    mgmtPort = ((ServletWebServerApplicationContext) ctx).getWebServer().getPort();
    listenerPort = ctx.getBean(MockListenerConfiguration.ListenerPortHolder.class).port();
  }

  // --- http helpers ------------------------------------------------------------------

  private HttpResponse<String> send(int port, String method, String path, String body, Duration timeout,
      String... headers) throws Exception {
    HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
        .header("Content-Type", "application/json");
    if (timeout != null) {
      b.timeout(timeout);
    }
    for (int i = 0; i < headers.length; i += 2) {
      b.header(headers[i], headers[i + 1]);
    }
    b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
    return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
  }

  private HttpResponse<String> mgmt(String method, String path, String body, String... headers) throws Exception {
    return send(mgmtPort, method, path, body, null, headers);
  }

  private HttpResponse<String> mock(String method, String path, String body, String... headers) throws Exception {
    return send(listenerPort, method, "/s/" + SLUG + path, body, null, headers);
  }

  private static JsonNode json(String body) throws Exception {
    return mapper.readTree(body);
  }

  private String api(String suffix) {
    return "/api/v1/sandboxes/" + sandboxId + suffix;
  }

  private String etag(int revision) throws Exception {
    return mgmt("GET", api("/revisions/" + revision), null).headers().firstValue("ETag").orElseThrow()
        .replace("\"", "");
  }

  private static ConditionFactory await() {
    return Awaitility.await().atMost(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(100));
  }

  private String state(String key) throws Exception {
    return json(mock("GET", "/transfers/" + key, null).body()).path("status").asText();
  }

  private List<Received> hooksFor(String key) {
    synchronized (received) {
      return received.stream().filter(r -> {
        try {
          return key.equals(json(r.body()).path("key").asText());
        } catch (Exception e) {
          return false;
        }
      }).toList();
    }
  }

  private JsonNode delivery(String key) throws Exception {
    for (JsonNode item : json(mgmt("GET", api("/deliveries?size=100"), null).body()).path("items")) {
      if (key.equals(item.path("entityKey").asText())) {
        return item;
      }
    }
    return null;
  }

  private long instancesTotal() throws Exception {
    return json(mgmt("GET", api("/instances"), null).body()).path("total").asLong();
  }

  private String postTransfer(String referenceId, String... headers) throws Exception {
    HttpResponse<String> r = mock("POST", "/transfers", "{\"referenceId\":\"" + referenceId + "\"}", headers);
    assertThat(r.statusCode()).as(r.body()).isEqualTo(202);
    return json(r.body()).get("transferId").asText();
  }

  private static long distinct(List<Received> hooks, String header) {
    return hooks.stream().map(r -> r.headers().get(header)).distinct().count();
  }

  // --- the flow ----------------------------------------------------------------------

  @Test
  void paymentExampleSurvivesFaultsDuplicatesTimeoutAndRestart() throws Exception {
    start();
    try {
      // A. AI draft -> review -> publish (revision 1)
      HttpResponse<String> provider = mgmt("POST", "/api/v1/ai/providers",
          "{\"type\":\"openai-compatible\",\"name\":\"golden\",\"baseUrl\":\"http://127.0.0.1:" + aiPort
              + "/v1\",\"apiKey\":\"test-key-not-real\"}");
      assertThat(provider.statusCode()).as(provider.body()).isEqualTo(201);
      HttpResponse<String> defaults = mgmt("PUT", "/api/v1/ai/defaults",
          "{\"providerId\":\"" + json(provider.body()).get("id").asText() + "\",\"model\":\"test-model\"}");
      assertThat(defaults.statusCode()).as(defaults.body()).isEqualTo(200);
      ObjectNode promptBody = mapper.createObjectNode().put("prompt", PROMPT);
      HttpResponse<String> proposal = mgmt("POST", "/api/v1/ai/drafts", promptBody.toString());
      assertThat(proposal.statusCode()).as(proposal.body()).isEqualTo(200);
      JsonNode proposed = json(proposal.body());
      assertThat(proposed.get("valid").asBoolean()).as(proposal.body()).isTrue();
      assertThat(proposed.get("definition").get("endpoints")).hasSize(2);

      HttpResponse<String> created = mgmt("POST", "/api/v1/sandboxes", "{\"name\":\"Golden\",\"slug\":\"" + SLUG + "\"}");
      assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
      sandboxId = json(created.body()).get("id").asText();
      assertThat(mgmt("PUT", api("/callback-signing-secret"), "{\"secret\":\"" + SECRET + "\"}").statusCode())
          .isEqualTo(204);
      assertThat(mgmt("POST", api("/drafts"), "{}").statusCode()).isIn(200, 201);
      HttpResponse<String> put = mgmt("PUT", api("/drafts/1"), mapper.writeValueAsString(proposed.get("definition")),
          "If-Match", etag(1));
      assertThat(put.statusCode()).as(put.body()).isEqualTo(200);
      HttpResponse<String> published = mgmt("POST", api("/drafts/1/publish"), null);
      assertThat(published.statusCode()).as(published.body()).isEqualTo(200);

      // B. delayed success with one signed webhook
      HttpResponse<String> first = mock("POST", "/transfers", "{\"referenceId\":\"ORDER-1\"}",
          "Authorization", "Bearer synthetic-token");
      assertThat(first.statusCode()).as(first.body()).isEqualTo(202);
      assertThat(json(first.body()).get("status").asText()).isEqualTo("PROCESSING");
      assertThat(json(first.body()).get("referenceId").asText()).isEqualTo("ORDER-1");
      String t0 = json(first.body()).get("transferId").asText();
      assertThat(state(t0)).isEqualTo("PROCESSING");

      CLOCK.advance(Duration.ofMillis(9999));
      Thread.sleep(500);
      assertThat(state(t0)).isEqualTo("PROCESSING");
      CLOCK.advance(Duration.ofMillis(1));
      await().untilAsserted(() -> assertThat(state(t0)).isEqualTo("SUCCESS"));

      await().untilAsserted(() -> assertThat(hooksFor(t0)).hasSize(1));
      Received hook0 = hooksFor(t0).get(0);
      assertThat(hook0.path()).isEqualTo("/webhooks/transfers");
      assertThat(hook0.headers().get("mockrift-signature"))
          .isEqualTo(CallbackSigner.compute(SECRET, hook0.headers().get("mockrift-timestamp"), hook0.body()));
      assertThat(json(hook0.body()).get("eventType").asText()).isEqualTo("transfer.completed");
      assertThat(json(hook0.body()).get("status").asText()).isEqualTo("SUCCESS");
      Thread.sleep(500);
      assertThat(hooksFor(t0)).hasSize(1); // revision 1 has no duplicates

      HttpResponse<String> requests = mgmt("GET", api("/requests?size=100"), null);
      assertThat(json(requests.body()).get("total").asLong()).isGreaterThanOrEqualTo(3);
      assertThat(requests.body()).doesNotContain("synthetic-token");

      // C. faults example: 503, timeout with commit, idempotent retry, duplicate webhook
      assertThat(mgmt("POST", api("/drafts"), "{}").statusCode()).isIn(200, 201);
      ObjectNode importBody = mapper.createObjectNode().put("content", example("scenario-faults.yaml")).put("format", "auto");
      HttpResponse<String> imported = mgmt("POST", api("/drafts/2/import"), importBody.toString(), "If-Match", etag(2));
      assertThat(imported.statusCode()).as(imported.body()).isEqualTo(200);
      assertThat(json(imported.body()).path("errors")).isEmpty();
      HttpResponse<String> published2 = mgmt("POST", api("/drafts/2/publish"), null);
      assertThat(published2.statusCode()).as(published2.body()).isEqualTo(200);
      HttpResponse<String> reset1 = mgmt("POST", api("/runs/reset"), "{\"seed\":42}");
      assertThat(reset1.statusCode()).as(reset1.body()).isEqualTo(200);
      assertThat(json(reset1.body()).get("seed").asLong()).isEqualTo(42);
      String run1 = json(reset1.body()).get("id").asText();
      assertThat(mock("GET", "/transfers/" + t0, null).statusCode()).isEqualTo(404);

      HttpResponse<String> unavailable = mock("POST", "/transfers", "{\"referenceId\":\"ORDER-2\"}");
      assertThat(unavailable.statusCode()).as(unavailable.body()).isEqualTo(503);
      assertThat(json(unavailable.body()).at("/error/code").asText()).isEqualTo("SIMULATED_FAULT");
      assertThat(unavailable.headers().firstValue("Retry-After")).contains("1");
      assertThat(instancesTotal()).isZero();

      assertThatThrownBy(() -> send(listenerPort, "POST", "/s/" + SLUG + "/transfers",
          "{\"referenceId\":\"ORDER-2\"}", Duration.ofSeconds(2), "Idempotency-Key", "golden-1"))
          .isInstanceOf(HttpTimeoutException.class);

      // the held response is still in flight: retries answer 409 until it finishes, then the replay
      AtomicReference<HttpResponse<String>> replay = new AtomicReference<>();
      Awaitility.await().atMost(Duration.ofSeconds(40)).pollInterval(Duration.ofSeconds(1)).until(() -> {
        HttpResponse<String> r = mock("POST", "/transfers", "{\"referenceId\":\"ORDER-2\"}",
            "Idempotency-Key", "golden-1");
        if (r.statusCode() == 202) {
          replay.set(r);
          return true;
        }
        return false;
      });
      assertThat(replay.get().headers().firstValue("Idempotent-Replayed")).contains("true");
      String t1 = json(replay.get().body()).get("transferId").asText();
      assertThat(instancesTotal()).isEqualTo(1);

      CLOCK.advance(Duration.ofSeconds(10));
      await().untilAsserted(() -> assertThat(state(t1)).isEqualTo("SUCCESS"));
      await().untilAsserted(() -> assertThat(hooksFor(t1)).hasSize(2));
      assertThat(distinct(hooksFor(t1), "mockrift-event-id")).isEqualTo(1);
      assertThat(distinct(hooksFor(t1), "mockrift-attempt-id")).isEqualTo(2);
      await().untilAsserted(() -> {
        JsonNode d = delivery(t1);
        assertThat(d).isNotNull();
        assertThat(d.get("status").asText()).isEqualTo("DONE");
        assertThat(d.get("duplicatesSent").asInt()).isEqualTo(1);
      });

      // D. real restart: a retry in flight, and a transfer that falls due while the app is down
      script.add(503);
      String t2 = postTransfer("ORDER-3");
      CLOCK.advance(Duration.ofSeconds(10));
      await().untilAsserted(() -> {
        JsonNode d = delivery(t2);
        assertThat(d).isNotNull();
        assertThat(d.get("attempts").asInt()).isEqualTo(1);
        assertThat(d.get("status").asText()).isEqualTo("PENDING");
        assertThat(d.get("lastErrorCode").asText()).isEqualTo("HTTP_503");
      });
      assertThat(hooksFor(t2)).hasSize(1);

      String t3 = postTransfer("ORDER-4");
      assertThat(state(t3)).isEqualTo("PROCESSING");

      ctx.close();
      CLOCK.advance(Duration.ofSeconds(60));
      start();

      assertThat(json(mgmt("GET", api("/runs/active"), null).body()).get("id").asText()).isEqualTo(run1);
      await().untilAsserted(() -> {
        assertThat(state(t2)).isEqualTo("SUCCESS");
        assertThat(state(t3)).isEqualTo("SUCCESS");
      });

      await().untilAsserted(() -> assertThat(hooksFor(t2)).hasSize(3)); // failed attempt, success, duplicate
      assertThat(distinct(hooksFor(t2), "mockrift-event-id")).isEqualTo(1);
      assertThat(distinct(hooksFor(t2), "mockrift-attempt-id")).isEqualTo(3);
      await().untilAsserted(() -> assertThat(delivery(t2).get("status").asText()).isEqualTo("DONE"));
      await().untilAsserted(() -> assertThat(hooksFor(t3)).hasSize(2));
      assertThat(distinct(hooksFor(t3), "mockrift-event-id")).isEqualTo(1);
      assertThat(distinct(hooksFor(t3), "mockrift-attempt-id")).isEqualTo(2);

      // E. reset keeps history
      HttpResponse<String> reset2 = mgmt("POST", api("/runs/reset"), "{\"seed\":42}");
      assertThat(reset2.statusCode()).as(reset2.body()).isEqualTo(200);
      assertThat(json(reset2.body()).get("resetFrom").asText()).isEqualTo(run1);
      assertThat(json(reset2.body()).get("seed").asLong()).isEqualTo(42);
      assertThat(mock("GET", "/transfers/" + t3, null).statusCode()).isEqualTo(404);
      assertThat(mock("POST", "/transfers", "{}").statusCode()).isEqualTo(503); // sequence counter restarted
      assertThat(ctx.getBean(JdbcTemplate.class).queryForObject(
          "SELECT count(*) FROM simulation_instances WHERE run_id = ?", Long.class, UUID.fromString(run1)))
          .isEqualTo(3L);
    } finally {
      ctx.close();
    }
  }
}
