package dev.mockrift;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** P3-01 AI provider settings and prompt-to-draft proposals against an in-process fake provider (ADR-0010). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@ExtendWith(OutputCaptureExtension.class)
class MockriftAiTests {

  static final String KEY = "test-key-not-real";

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
    registry.add("mockrift.security.secret-key", () -> Base64.getEncoder().encodeToString(new byte[32]));
    registry.add("mockrift.callbacks.allowed-hosts", () -> "localhost");
    registry.add("mockrift.ai.timeout", () -> "2s");
    registry.add("mockrift.ai.max-concurrent", () -> "1");
  }

  // --- fake OpenAI-compatible provider ---------------------------------------
  record Reply(int status, String body, long delayMs, CountDownLatch started, CountDownLatch hold) {}

  record Call(String path, Map<String, String> headers, String body) {}

  static HttpServer provider;
  static String baseUrl;
  static final List<Call> calls = Collections.synchronizedList(new ArrayList<>());
  static final ConcurrentLinkedQueue<Reply> chatReplies = new ConcurrentLinkedQueue<>();
  static volatile int modelsStatus = 200;

  @BeforeAll
  static void startProvider() throws Exception {
    provider = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    provider.setExecutor(Executors.newCachedThreadPool());
    provider.createContext("/v1/models", exchange -> {
      record(exchange);
      byte[] body = "{\"object\":\"list\",\"data\":[{\"id\":\"zeta\"},{\"id\":\"alpha\"},{\"id\":7}]}"
          .getBytes(StandardCharsets.UTF_8);
      send(exchange, modelsStatus, modelsStatus == 200 ? body : "{\"error\":\"nope\"}".getBytes(StandardCharsets.UTF_8));
    });
    provider.createContext("/v1/chat/completions", exchange -> {
      calls.add(record(exchange));
      Reply reply = chatReplies.poll();
      if (reply == null) {
        reply = new Reply(500, "{\"error\":\"no scripted reply\"}", 0, null, null);
      }
      try {
        if (reply.started() != null) {
          reply.started().countDown();
        }
        if (reply.hold() != null) {
          reply.hold().await(20, TimeUnit.SECONDS);
        }
        if (reply.delayMs() > 0) {
          Thread.sleep(reply.delayMs());
        }
        send(exchange, reply.status(), reply.body().getBytes(StandardCharsets.UTF_8));
      } catch (Exception e) {
        // client gave up (timeout test): nothing to answer
      }
    });
    provider.start();
    baseUrl = "http://127.0.0.1:" + provider.getAddress().getPort() + "/v1";
  }

  @AfterAll
  static void stopProvider() {
    provider.stop(0);
  }

  private static Call record(com.sun.net.httpserver.HttpExchange exchange) throws java.io.IOException {
    Map<String, String> headers = new java.util.concurrent.ConcurrentHashMap<>();
    exchange.getRequestHeaders().forEach((k, v) -> headers.put(k.toLowerCase(), v.get(0)));
    String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
    Call call = new Call(exchange.getRequestURI().getPath(), headers, body);
    if (exchange.getRequestURI().getPath().endsWith("/models")) {
      calls.add(call);
    }
    return call;
  }

  private static void send(com.sun.net.httpserver.HttpExchange exchange, int status, byte[] body)
      throws java.io.IOException {
    exchange.getResponseHeaders().add("Content-Type", "application/json");
    exchange.sendResponseHeaders(status, body.length);
    exchange.getResponseBody().write(body);
    exchange.close();
  }

  private static Reply ok(String content) throws Exception {
    return new Reply(200, chatBody(content), 0, null, null);
  }

  private static String chatBody(String content) throws Exception {
    return "{\"id\":\"c1\",\"object\":\"chat.completion\",\"created\":1,\"model\":\"test-model\",\"choices\":[{\"index\":0,"
        + "\"message\":{\"role\":\"assistant\",\"content\":" + new ObjectMapper().writeValueAsString(content)
        + "},\"finish_reason\":\"stop\"}],\"usage\":{\"prompt_tokens\":1,\"completion_tokens\":1,\"total_tokens\":2}}";
  }

  private static List<Call> chatCalls() {
    synchronized (calls) {
      return calls.stream().filter(c -> c.path().endsWith("/chat/completions")).toList();
    }
  }

  // --- harness ---------------------------------------------------------------
  @Autowired Environment env;
  @Autowired JdbcTemplate jdbc;

  private final ObjectMapper mapper = new ObjectMapper();
  private final HttpClient http = HttpClient.newHttpClient();
  private static final AtomicInteger counter = new AtomicInteger();

  @BeforeEach
  void reset() {
    calls.clear();
    chatReplies.clear();
    modelsStatus = 200;
    jdbc.update("DELETE FROM ai_settings");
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

  private HttpResponse<String> saveSettings(String url, String key, boolean consent) throws Exception {
    ObjectNode body = mapper.createObjectNode().put("baseUrl", url).put("model", "test-model").put("consent", consent);
    if (key != null) {
      body.put("apiKey", key);
    }
    return mgmt("PUT", "/api/v1/ai/settings", body.toString());
  }

  private void configure() throws Exception {
    assertThat(saveSettings(baseUrl, KEY, true).statusCode()).isEqualTo(200);
  }

  private HttpResponse<String> generate(String prompt) throws Exception {
    return mgmt("POST", "/api/v1/ai/drafts", mapper.createObjectNode().put("prompt", prompt).toString());
  }

  private String errorCode(HttpResponse<String> r) throws Exception {
    return mapper.readTree(r.body()).path("error").path("code").asText();
  }

  private String draft() throws Exception {
    String slug = "ai-" + counter.incrementAndGet();
    HttpResponse<String> created = mgmt("POST", "/api/v1/sandboxes", "{\"name\":\"S\",\"slug\":\"" + slug + "\"}");
    assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
    String id = mapper.readTree(created.body()).get("id").asText();
    mgmt("POST", "/api/v1/sandboxes/" + id + "/drafts", "{}");
    return id;
  }

  private static String paymentExample() throws Exception {
    return Files.readString(Path.of("../../examples/payment-provider/scenario.json"));
  }

  private static final String VALID_SMALL = "{\"schemaVersion\":\"0.3\",\"name\":\"s\",\"endpoints\":["
      + "{\"method\":\"GET\",\"path\":\"/a\",\"response\":{\"status\":200,\"body\":\"ok\",\"delayMs\":%s}}]}";

  // --- 1. settings -------------------------------------------------------------
  @Test
  void settingsAreWriteOnlyEncryptedAndGuarded() throws Exception {
    JsonNode fresh = mapper.readTree(mgmt("GET", "/api/v1/ai/settings", null).body());
    assertThat(fresh.get("apiKeySet").asBoolean()).isFalse();
    assertThat(fresh.get("ready").asBoolean()).isFalse();
    assertThat(fresh.get("encryptionAvailable").asBoolean()).isTrue();

    HttpResponse<String> put = saveSettings(baseUrl + "/", KEY, true);
    assertThat(put.statusCode()).as(put.body()).isEqualTo(200);
    HttpResponse<String> get = mgmt("GET", "/api/v1/ai/settings", null);
    assertThat(get.body()).doesNotContain("apiKey\"").doesNotContain(KEY);
    assertThat(put.body()).doesNotContain(KEY);
    JsonNode view = mapper.readTree(get.body());
    assertThat(view.get("baseUrl").asText()).isEqualTo(baseUrl);
    assertThat(view.get("ready").asBoolean()).isTrue();
    String stored = jdbc.queryForObject("SELECT api_key_enc FROM ai_settings", String.class);
    assertThat(stored).startsWith("v2:").doesNotContain(KEY);

    // no apiKey keeps the stored key
    assertThat(mapper.readTree(saveSettings(baseUrl, null, true).body()).get("apiKeySet").asBoolean()).isTrue();

    // another base URL without a key drops key and consent
    JsonNode moved = mapper.readTree(saveSettings("http://127.0.0.1:1/v1", null, false).body());
    assertThat(moved.get("apiKeySet").asBoolean()).isFalse();
    assertThat(moved.get("consentGiven").asBoolean()).isFalse();

    for (String bad : List.of("ftp://x/v1", "http://user:p@127.0.0.1/v1", "http://169.254.169.254/v1")) {
      HttpResponse<String> r = saveSettings(bad, KEY, true);
      assertThat(r.statusCode()).as(bad).isEqualTo(400);
      assertThat(errorCode(r)).isEqualTo("AI_BASE_URL_INVALID");
    }

    assertThat(mgmt("DELETE", "/api/v1/ai/settings", null).statusCode()).isEqualTo(204);
    assertThat(mapper.readTree(mgmt("GET", "/api/v1/ai/settings", null).body()).get("apiKeySet").asBoolean()).isFalse();
  }

  // --- 2. models -----------------------------------------------------------------
  @Test
  void listsModelsWithBearerKeyAndMapsAuthFailure() throws Exception {
    configure();
    HttpResponse<String> r = mgmt("GET", "/api/v1/ai/models", null);
    assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
    assertThat(mapper.readTree(r.body()).get("models")).extracting(JsonNode::asText).containsExactly("alpha", "zeta");
    assertThat(calls.get(0).headers().get("authorization")).isEqualTo("Bearer " + KEY);

    modelsStatus = 401;
    HttpResponse<String> denied = mgmt("GET", "/api/v1/ai/models", null);
    assertThat(denied.statusCode()).isEqualTo(502);
    assertThat(errorCode(denied)).isEqualTo("AI_PROVIDER_AUTH");
  }

  // --- 3. golden flow ------------------------------------------------------------
  @Test
  void generatesValidProposalThatCanBeAppliedAndPublished() throws Exception {
    configure();
    chatReplies.add(ok("```json\n" + paymentExample() + "\n```"));
    HttpResponse<String> r = generate("Payment API with transfers");
    assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
    JsonNode proposal = mapper.readTree(r.body());
    assertThat(proposal.get("valid").asBoolean()).as(r.body()).isTrue();
    assertThat(proposal.get("attempts").asInt()).isEqualTo(1);
    assertThat(proposal.get("definition").get("endpoints")).hasSize(2);

    List<Call> chat = chatCalls();
    assertThat(chat).hasSize(1);
    assertThat(chat.get(0).body()).contains("<request>\\nPayment API with transfers\\n</request>").doesNotContain(KEY);
    assertThat(chat.get(0).headers().get("authorization")).isEqualTo("Bearer " + KEY);

    String id = draft();
    String etag = mgmt("GET", "/api/v1/sandboxes/" + id + "/revisions/1", null)
        .headers().firstValue("ETag").orElseThrow().replace("\"", "");
    HttpResponse<String> put = mgmt("PUT", "/api/v1/sandboxes/" + id + "/drafts/1",
        mapper.writeValueAsString(proposal.get("definition")), "If-Match", etag);
    assertThat(put.statusCode()).as(put.body()).isEqualTo(200);
    HttpResponse<String> publish = mgmt("POST", "/api/v1/sandboxes/" + id + "/drafts/1/publish", null);
    assertThat(publish.statusCode()).as(publish.body()).isEqualTo(200);
  }

  // --- 4/5. repair and invalid ----------------------------------------------------
  @Test
  void repairsOnceWithValidatorErrorsInTheSecondPrompt() throws Exception {
    configure();
    chatReplies.add(ok(VALID_SMALL.formatted("-5")));
    chatReplies.add(ok(VALID_SMALL.formatted("0")));
    HttpResponse<String> r = generate("tiny api");
    assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
    JsonNode proposal = mapper.readTree(r.body());
    assertThat(proposal.get("valid").asBoolean()).isTrue();
    assertThat(proposal.get("attempts").asInt()).isEqualTo(2);
    assertThat(chatCalls()).hasSize(2);
    assertThat(chatCalls().get(1).body()).contains("SCHEMA_VIOLATION");
  }

  @Test
  void invalidTwiceIsReturnedWithDiagnosticsNotThrown() throws Exception {
    configure();
    String bad = "{\"schemaVersion\":\"0.3\",\"name\":\"s\",\"script\":\"x\",\"endpoints\":[]}";
    chatReplies.add(ok(bad));
    chatReplies.add(ok(bad));
    HttpResponse<String> r = generate("tiny api");
    assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
    JsonNode proposal = mapper.readTree(r.body());
    assertThat(proposal.get("valid").asBoolean()).isFalse();
    assertThat(proposal.get("errors")).isNotEmpty();
    assertThat(proposal.get("errors")).anyMatch(e -> e.get("code").asText().equals("SCHEMA_VIOLATION"));
  }

  // --- 6. provider failures --------------------------------------------------------
  @Test
  void mapsProviderFailuresToBadGatewayWithoutRepair() throws Exception {
    configure();
    Map<Integer, String> byStatus = Map.of(401, "AI_PROVIDER_AUTH", 429, "AI_PROVIDER_RATE_LIMITED",
        500, "AI_PROVIDER_ERROR");
    for (Map.Entry<Integer, String> e : byStatus.entrySet()) {
      calls.clear();
      chatReplies.add(new Reply(e.getKey(), "{\"error\":{\"message\":\"x\"}}", 0, null, null));
      HttpResponse<String> r = generate("tiny api");
      assertThat(r.statusCode()).as(r.body()).isEqualTo(502);
      assertThat(errorCode(r)).isEqualTo(e.getValue());
      assertThat(chatCalls()).hasSize(1);
    }

    calls.clear();
    chatReplies.add(new Reply(200, chatBody("late"), 4000, null, null));
    HttpResponse<String> slow = generate("tiny api");
    assertThat(slow.statusCode()).as(slow.body()).isEqualTo(502);
    assertThat(errorCode(slow)).isEqualTo("AI_PROVIDER_TIMEOUT");
    assertThat(chatCalls()).hasSize(1);

    calls.clear();
    chatReplies.add(ok("I cannot do that"));
    chatReplies.add(ok("still no"));
    HttpResponse<String> prose = generate("tiny api");
    assertThat(prose.statusCode()).isEqualTo(502);
    assertThat(errorCode(prose)).isEqualTo("AI_OUTPUT_INVALID");
    assertThat(chatCalls()).hasSize(2);
  }

  // --- 7. gates ------------------------------------------------------------------
  @Test
  void refusesWithoutConfigurationConsentOrValidPrompt() throws Exception {
    HttpResponse<String> none = generate("x");
    assertThat(none.statusCode()).isEqualTo(409);
    assertThat(errorCode(none)).isEqualTo("AI_NOT_CONFIGURED");

    assertThat(saveSettings(baseUrl, KEY, false).statusCode()).isEqualTo(200);
    HttpResponse<String> noConsent = generate("x");
    assertThat(noConsent.statusCode()).isEqualTo(409);
    assertThat(errorCode(noConsent)).isEqualTo("AI_CONSENT_REQUIRED");

    configure();
    for (String prompt : List.of("   ", "x".repeat(8001))) {
      HttpResponse<String> r = generate(prompt);
      assertThat(r.statusCode()).isEqualTo(400);
      assertThat(errorCode(r)).isEqualTo("AI_PROMPT_INVALID");
    }
    assertThat(chatCalls()).isEmpty();
  }

  // --- 7b. free-form chat ----------------------------------------------------------
  private HttpResponse<String> chat(String prompt) throws Exception {
    return mgmt("POST", "/api/v1/ai/chat", mapper.createObjectNode().put("prompt", prompt).toString());
  }

  @Test
  void chatAnswersProseAndEnforcesGates() throws Exception {
    HttpResponse<String> none = chat("hi");
    assertThat(none.statusCode()).isEqualTo(409);
    assertThat(errorCode(none)).isEqualTo("AI_NOT_CONFIGURED");

    configure();
    chatReplies.add(ok("  Hello! Ask me about your scenario.\n"));
    HttpResponse<String> r = chat("hi");
    assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
    JsonNode reply = mapper.readTree(r.body());
    assertThat(reply.get("answer").asText()).isEqualTo("Hello! Ask me about your scenario.");
    assertThat(reply.get("model").asText()).isEqualTo("test-model");
    assertThat(chatCalls().get(0).body()).contains("<request>\\nhi\\n</request>").contains("Mockrift assistant");

    chatReplies.add(ok("It has one endpoint."));
    calls.clear();
    HttpResponse<String> withDef = mgmt("POST", "/api/v1/ai/chat",
        "{\"prompt\":\"what does it do?\",\"definition\":{\"name\":\"zz-marker\",\"endpoints\":[]}}");
    assertThat(withDef.statusCode()).as(withDef.body()).isEqualTo(200);
    assertThat(chatCalls().get(0).body()).contains("<definition>").contains("zz-marker");

    HttpResponse<String> tooLong = chat("x".repeat(9000));
    assertThat(tooLong.statusCode()).isEqualTo(400);
    assertThat(errorCode(tooLong)).isEqualTo("AI_PROMPT_INVALID");
    assertThat(chat("  ").statusCode()).isEqualTo(400);

    chatReplies.add(ok("   "));
    HttpResponse<String> blank = chat("hi");
    assertThat(blank.statusCode()).isEqualTo(502);
    assertThat(errorCode(blank)).isEqualTo("AI_OUTPUT_INVALID");

    chatReplies.add(ok("y".repeat(70_000)));
    String big = mapper.readTree(chat("hi").body()).get("answer").asText();
    assertThat(big).hasSize(64_000 + "\n[truncated]".length()).endsWith("\n[truncated]");
  }

  // --- 8. concurrency ----------------------------------------------------------------
  @Test
  void secondConcurrentRequestIsRejectedAsBusy() throws Exception {
    configure();
    CountDownLatch started = new CountDownLatch(1);
    CountDownLatch hold = new CountDownLatch(1);
    chatReplies.add(new Reply(200, chatBody(VALID_SMALL.formatted("0")), 0, started, hold));
    var first = java.util.concurrent.CompletableFuture.supplyAsync(() -> {
      try {
        return generate("first");
      } catch (Exception e) {
        throw new RuntimeException(e);
      }
    });
    assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();
    HttpResponse<String> second = generate("second");
    assertThat(second.statusCode()).isEqualTo(429);
    assertThat(errorCode(second)).isEqualTo("AI_BUSY");
    hold.countDown();
    assertThat(first.get(10, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
  }

  // --- 9. log hygiene ----------------------------------------------------------------
  @Test
  void keyNeverAppearsInLogs(CapturedOutput output) throws Exception {
    configure();
    chatReplies.add(ok(VALID_SMALL.formatted("0")));
    assertThat(generate("tiny api").statusCode()).isEqualTo(200);
    chatReplies.add(new Reply(401, "{\"error\":{\"message\":\"bad key\"}}", 0, null, null));
    assertThat(generate("tiny api").statusCode()).isEqualTo(502);
    assertThat(output.getAll()).doesNotContain(KEY);
  }

  // --- 10-13. enrichment (P3-02) ----------------------------------------------------
  private static final String PETS_OPENAPI = """
      openapi: 3.0.3
      info:
        title: Pets
        version: "1"
      paths:
        /pets:
          get:
            responses:
              "200":
                description: ok
                content:
                  application/json:
                    example:
                      items: []
          post:
            responses:
              "201":
                description: created
                content:
                  application/json:
                    example:
                      id: 7
        /pets/{id}:
          delete:
            responses:
              "204":
                description: gone
      """;

  private static final String PETS_ENRICHED = "{\"schemaVersion\":\"0.3\",\"name\":\"Pets\","
      + "\"entities\":[{\"type\":\"pet\",\"states\":[\"NEW\",\"READY\"],\"initialState\":\"NEW\","
      + "\"transitions\":[{\"from\":\"NEW\",\"to\":\"READY\",\"afterMs\":1000}]}],\"endpoints\":["
      + "{\"method\":\"GET\",\"path\":\"/pets\",\"response\":{\"status\":200,\"bodyJson\":{\"items\":[]}}},"
      + "{\"method\":\"POST\",\"path\":\"/pets\",\"entity\":{\"type\":\"pet\",\"action\":\"create\"},"
      + "\"response\":{\"status\":201,\"bodyJson\":{\"id\":\"{{instance.key}}\",\"state\":\"{{instance.state}}\"}}},"
      + "{\"method\":\"DELETE\",\"path\":\"/pets/{id}\",\"response\":{\"status\":204}}]}";

  private HttpResponse<String> enrich(Object definition, String instructions) throws Exception {
    ObjectNode body = mapper.createObjectNode().put("instructions", instructions);
    body.set("definition", mapper.valueToTree(definition));
    return mgmt("POST", "/api/v1/ai/enrichments", body.toString());
  }

  private static Map<String, Object> smallDefinition() throws Exception {
    return new ObjectMapper().readValue(VALID_SMALL.formatted("0"), new com.fasterxml.jackson.core.type.TypeReference<>() {});
  }

  @Test
  void enrichSendsTheDraftBetweenDefinitionTags() throws Exception {
    configure();
    chatReplies.add(ok(VALID_SMALL.formatted("0")));
    HttpResponse<String> r = enrich(smallDefinition(), "add realism");
    assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
    assertThat(mapper.readTree(r.body()).get("valid").asBoolean()).isTrue();
    String sent = chatCalls().get(0).body();
    assertThat(sent).contains("<definition>\\n{\\\"schemaVersion\\\"").contains("</definition>")
        .contains("<request>\\nadd realism\\n</request>").doesNotContain(KEY);
  }

  @Test
  void enrichRestoresEndpointsTheModelDropped() throws Exception {
    configure();
    Map<String, Object> input = new ObjectMapper().readValue(
        "{\"schemaVersion\":\"0.3\",\"name\":\"Pets\",\"endpoints\":["
            + "{\"method\":\"GET\",\"path\":\"/pets\",\"response\":{\"status\":200}},"
            + "{\"id\":\"e2\",\"method\":\"DELETE\",\"path\":\"/pets/{id}\",\"response\":{\"status\":204}}]}",
        new com.fasterxml.jackson.core.type.TypeReference<>() {});
    chatReplies.add(ok("{\"schemaVersion\":\"0.3\",\"name\":\"Pets\",\"endpoints\":["
        + "{\"method\":\"GET\",\"path\":\"/pets\",\"response\":{\"status\":200,\"body\":\"ok\"}}]}"));
    HttpResponse<String> r = enrich(input, "");
    assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
    JsonNode proposal = mapper.readTree(r.body());
    assertThat(proposal.get("definition").get("endpoints")).hasSize(2);
    assertThat(proposal.at("/definition/endpoints/1/path").asText()).isEqualTo("/pets/{id}");
    assertThat(proposal.at("/definition/endpoints/1").has("id")).isFalse();
    assertThat(proposal.get("warnings")).anyMatch(w -> w.asText().startsWith("AI removed DELETE /pets/{id}"));
    assertThat(proposal.get("valid").asBoolean()).isTrue();
  }

  @Test
  void enrichRejectsOversizedAndEndpointlessDefinitionsWithoutCallingTheProvider() throws Exception {
    configure();
    Map<String, Object> big = smallDefinition();
    big.put("name", "x".repeat(200_001));
    HttpResponse<String> r = enrich(big, "");
    assertThat(r.statusCode()).isEqualTo(400);
    assertThat(errorCode(r)).isEqualTo("AI_INPUT_TOO_LARGE");

    HttpResponse<String> none = enrich(Map.of("name", "x"), "");
    assertThat(none.statusCode()).isEqualTo(400);
    assertThat(errorCode(none)).isEqualTo("BAD_REQUEST");
    assertThat(chatCalls()).isEmpty();
  }

  @Test
  void importedOpenApiDraftCanBeEnrichedAppliedAndPublished() throws Exception {
    configure();
    String id = draft();
    String etag = mgmt("GET", "/api/v1/sandboxes/" + id + "/revisions/1", null)
        .headers().firstValue("ETag").orElseThrow().replace("\"", "");
    HttpResponse<String> imported = mgmt("POST", "/api/v1/sandboxes/" + id + "/drafts/1/import",
        mapper.createObjectNode().put("content", PETS_OPENAPI).put("format", "openapi").toString(), "If-Match", etag);
    assertThat(imported.statusCode()).as(imported.body()).isEqualTo(200);
    JsonNode definition = mapper.readTree(imported.body()).at("/revision/definition");
    assertThat(definition.get("endpoints")).hasSize(3);

    chatReplies.add(ok(PETS_ENRICHED));
    HttpResponse<String> r = enrich(definition, "pets become ready");
    assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
    JsonNode proposal = mapper.readTree(r.body());
    assertThat(proposal.get("valid").asBoolean()).as(r.body()).isTrue();
    assertThat(proposal.at("/definition/entities/0/type").asText()).isEqualTo("pet");

    String etag2 = mgmt("GET", "/api/v1/sandboxes/" + id + "/revisions/1", null)
        .headers().firstValue("ETag").orElseThrow().replace("\"", "");
    HttpResponse<String> put = mgmt("PUT", "/api/v1/sandboxes/" + id + "/drafts/1",
        mapper.writeValueAsString(proposal.get("definition")), "If-Match", etag2);
    assertThat(put.statusCode()).as(put.body()).isEqualTo(200);
    HttpResponse<String> publish = mgmt("POST", "/api/v1/sandboxes/" + id + "/drafts/1/publish", null);
    assertThat(publish.statusCode()).as(publish.body()).isEqualTo(200);
  }
}
