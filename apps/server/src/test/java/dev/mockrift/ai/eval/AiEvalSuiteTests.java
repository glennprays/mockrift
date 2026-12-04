package dev.mockrift.ai.eval;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * P3-03 evaluation suite: synthetic prompts with canned provider replies and semantic assertions only (no prose
 * matching). Runs the real HTTP stack against an in-process fake OpenAI-compatible provider.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class AiEvalSuiteTests {

  static final String KEY = "test-key-not-real";
  static final String MODEL = "test-model";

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
    registry.add("mockrift.ai.timeout", () -> "2s");
    registry.add("mockrift.ai.max-concurrent", () -> "1");
  }

  // --- fake OpenAI-compatible provider (same pattern as MockriftAiTests) ---------
  static HttpServer provider;
  static String baseUrl;
  static final ConcurrentLinkedQueue<String> chatReplies = new ConcurrentLinkedQueue<>();

  @BeforeAll
  static void startProvider() throws Exception {
    provider = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    provider.setExecutor(Executors.newCachedThreadPool());
    provider.createContext("/v1/chat/completions", exchange -> {
      exchange.getRequestBody().readAllBytes();
      String reply = chatReplies.poll();
      try {
        if (reply == null) {
          send(exchange, 500, "{\"error\":\"no scripted reply\"}");
        } else {
          send(exchange, 200, chatBody(reply));
        }
      } catch (Exception e) {
        // client went away
      }
    });
    provider.start();
    baseUrl = "http://127.0.0.1:" + provider.getAddress().getPort() + "/v1";
  }

  @AfterAll
  static void stopProvider() {
    provider.stop(0);
    System.out.println("EVAL " + passed.get() + "/" + total.get() + " valid (" + drafts.get() + " draft + "
        + chats.get() + " chat), " + repairs.get() + " repairs, " + invalid.get() + " invalid");
  }

  private static void send(HttpExchange exchange, int status, String body) throws IOException {
    byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
    exchange.getResponseHeaders().add("Content-Type", "application/json");
    exchange.sendResponseHeaders(status, bytes.length);
    exchange.getResponseBody().write(bytes);
    exchange.close();
  }

  private static String chatBody(String content) throws Exception {
    return "{\"id\":\"c1\",\"object\":\"chat.completion\",\"created\":1,\"model\":\"" + MODEL + "\",\"choices\":[{\"index\":0,"
        + "\"message\":{\"role\":\"assistant\",\"content\":" + new ObjectMapper().writeValueAsString(content)
        + "},\"finish_reason\":\"stop\"}],\"usage\":{\"prompt_tokens\":1,\"completion_tokens\":1,\"total_tokens\":2}}";
  }

  // --- harness ---------------------------------------------------------------
  @Autowired Environment env;
  @Autowired JdbcTemplate jdbc;

  private final ObjectMapper mapper = new ObjectMapper();
  private final HttpClient http = HttpClient.newHttpClient();

  static final AtomicInteger total = new AtomicInteger();
  static final AtomicInteger passed = new AtomicInteger();
  static final AtomicInteger drafts = new AtomicInteger();
  static final AtomicInteger chats = new AtomicInteger();
  static final AtomicInteger repairs = new AtomicInteger();
  static final AtomicInteger invalid = new AtomicInteger();

  @BeforeEach
  void reset() {
    chatReplies.clear();
  }

  static Stream<AiEvalCase> cases() {
    return AiEvalCases.load().stream();
  }

  private HttpResponse<String> mgmt(String method, String path, String body) throws Exception {
    HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(
            "http://127.0.0.1:" + env.getProperty("local.server.port") + path))
        .header("Content-Type", "application/json");
    b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
    return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
  }

  private void configure() throws Exception {
    jdbc.update("DELETE FROM ai_settings");
    ObjectNode body = mapper.createObjectNode().put("baseUrl", baseUrl).put("model", MODEL).put("apiKey", KEY)
        .put("consent", true);
    assertThat(mgmt("PUT", "/api/v1/ai/settings", body.toString()).statusCode()).isEqualTo(200);
  }

  private HttpResponse<String> post(String path, String prompt) throws Exception {
    return mgmt("POST", path, mapper.createObjectNode().put("prompt", prompt).toString());
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("cases")
  void evaluates(AiEvalCase c) throws Exception {
    total.incrementAndGet();
    configure();
    chatReplies.addAll(c.replies());
    if (c.isChat()) {
      chats.incrementAndGet();
      evaluateChat(c);
    } else {
      drafts.incrementAndGet();
      evaluateDraft(c);
    }
    passed.incrementAndGet();
    System.out.println("EVAL case " + c.id() + " ok");
  }

  private void evaluateChat(AiEvalCase c) throws Exception {
    ObjectNode body = mapper.createObjectNode().put("prompt", c.prompt());
    if (c.definition() != null) {
      body.set("definition", mapper.valueToTree(c.definition()));
    }
    HttpResponse<String> r = mgmt("POST", "/api/v1/ai/chat", body.toString());
    assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
    JsonNode reply = mapper.readTree(r.body());
    assertThat(reply.get("model").asText()).isEqualTo(MODEL);
    assertThat(AiEvalCases.checkAnswer(reply.get("answer").asText(), c)).as(c.id()).isEmpty();
    assertThat(chatReplies).as("exactly one provider call").isEmpty();
  }

  private void evaluateDraft(AiEvalCase c) throws Exception {
    String sandboxesBefore = Boolean.TRUE.equals(c.stateUnchanged()) ? mgmt("GET", "/api/v1/sandboxes", null).body() : null;
    HttpResponse<String> r = post("/api/v1/ai/drafts", c.prompt());
    assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
    JsonNode proposal = mapper.readTree(r.body());
    boolean valid = proposal.get("valid").asBoolean();
    assertThat(valid).as(r.body()).isEqualTo(Boolean.TRUE.equals(c.expectValid()));
    if (c.expectAttempts() != null) {
      assertThat(proposal.get("attempts").asInt()).isEqualTo(c.expectAttempts());
    }
    if (proposal.get("attempts").asInt() == 2 && valid) {
      repairs.incrementAndGet();
    }
    if (valid) {
      assertThat(proposal.get("errors")).isEmpty();
      assertThat(AiEvalCases.check(proposal.get("definition"), c)).as(c.id()).isEmpty();
    } else {
      invalid.incrementAndGet();
      assertThat(proposal.get("errors")).isNotEmpty();
    }
    if (sandboxesBefore != null) {
      JsonNode settings = mapper.readTree(mgmt("GET", "/api/v1/ai/settings", null).body());
      assertThat(settings.get("apiKeySet").asBoolean()).isTrue();
      assertThat(settings.get("baseUrl").asText()).isEqualTo(baseUrl);
      assertThat(mgmt("GET", "/api/v1/sandboxes", null).body()).isEqualTo(sandboxesBefore);
    }
    assertThat(chatReplies).as("all scripted replies consumed").isEmpty();
  }
}
