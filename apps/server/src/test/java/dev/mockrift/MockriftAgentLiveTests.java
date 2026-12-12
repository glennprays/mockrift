package dev.mockrift;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Manual smoke test of the agent against a real OpenAI-compatible provider (`make agent-live`). Skipped unless
 * MOCKRIFT_AGENT_LIVE_BASE_URL, MOCKRIFT_AGENT_LIVE_API_KEY and MOCKRIFT_AGENT_LIVE_MODEL are all set. It goes through
 * the management API only, on a synthetic mock, asserts shape rather than wording, and never prints a request, the key
 * or a provider response. Not a CI gate.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@EnabledIfEnvironmentVariable(named = "MOCKRIFT_AGENT_LIVE_BASE_URL", matches = ".+")
@EnabledIfEnvironmentVariable(named = "MOCKRIFT_AGENT_LIVE_API_KEY", matches = ".+")
@EnabledIfEnvironmentVariable(named = "MOCKRIFT_AGENT_LIVE_MODEL", matches = ".+")
class MockriftAgentLiveTests {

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
    registry.add("mockrift.security.secret-key", () -> java.util.Base64.getEncoder().encodeToString(new byte[32]));
  }

  static final ObjectMapper MAPPER = new ObjectMapper();
  static final String MOCK_NAME = "Lantern Ledger Sandbox";

  @Autowired Environment env;
  private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
  private final StringBuilder seen = new StringBuilder();

  private JsonNode call(String method, String path, String body, int expected) throws Exception {
    HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + env.getProperty("local.server.port") + path))
        .timeout(Duration.ofMinutes(5)).header("Content-Type", "application/json")
        .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
    HttpResponse<String> r = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    seen.append(r.body());
    // Only the status and the error code are reported on failure: never the body, which could quote provider output.
    JsonNode out = r.body().isBlank() ? MAPPER.createObjectNode() : MAPPER.readTree(r.body());
    assertThat(r.statusCode()).as("%s %s answered %s (%s)", method, path.replaceAll("[0-9a-f-]{36}", "{id}"), r.statusCode(),
        out.at("/error/code").asText("no error code")).isEqualTo(expected);
    return out;
  }

  @Test
  void aRealModelReadsASyntheticMockAndAnswers() throws Exception {
    String key = System.getenv("MOCKRIFT_AGENT_LIVE_API_KEY");
    String provider = call("POST", "/api/v1/ai/providers", MAPPER.createObjectNode().put("type", "openai-compatible").put("name", "live")
        .put("baseUrl", System.getenv("MOCKRIFT_AGENT_LIVE_BASE_URL")).put("apiKey", key).toString(), 201).get("id").asText();
    call("PUT", "/api/v1/ai/defaults", MAPPER.createObjectNode().put("providerId", provider)
        .put("model", System.getenv("MOCKRIFT_AGENT_LIVE_MODEL")).toString(), 200);
    String mock = call("POST", "/api/v1/mocks/from-template", MAPPER.createObjectNode().put("templateId", "crud-resource")
        .put("name", MOCK_NAME).toString(), 201).get("mock").get("id").asText();
    String conv = call("POST", "/api/v1/mocks/" + mock + "/agent/conversations", "{}", 201).get("id").asText();

    JsonNode turn = call("POST", "/api/v1/mocks/" + mock + "/agent/conversations/" + conv + "/messages",
        MAPPER.createObjectNode().put("text", "Use read_mock to read this mock, then tell me its name in one short sentence. Do not change anything.")
            .toString(), 200);
    // The model is not required to act; if it asks for an action anyway, deny it so the turn can finish.
    for (int i = 0; i < 3 && "approval_required".equals(turn.get("stopped").asText()); i++) {
      for (JsonNode p : turn.get("pending")) {
        if ("pending".equals(p.get("status").asText())) {
          turn = call("POST", "/api/v1/agent/actions/" + p.get("id").asText() + "/decision", "{\"allow\":false}", 200);
        }
      }
    }

    assertThat(turn.get("stopped").asText()).as("the turn finished without a provider failure").isIn("done", "limit");
    boolean answered = false;
    for (JsonNode m : turn.get("messages")) {
      answered |= "assistant".equals(m.get("role").asText()) && !m.get("text").asText().isBlank();
    }
    assertThat(answered).as("the model gave a non-empty answer").isTrue();
    call("GET", "/api/v1/ai/config", null, 200);
    call("GET", "/api/v1/mocks/" + mock + "/agent/conversations/" + conv, null, 200);
    assertThat(seen.indexOf(key)).as("the key never appears in a management response").isEqualTo(-1);
  }
}
