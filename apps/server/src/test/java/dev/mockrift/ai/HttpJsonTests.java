package dev.mockrift.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import dev.mockrift.ai.ProviderFixture.Reply;
import java.net.ServerSocket;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Transport failures and unusable answers become typed provider errors with fixed sentences. Nothing the provider
 * sent (body, headers) and never the key reaches the error.
 */
class HttpJsonTests {

  static final String KEY = "sk-synthetic-never-echo-1234";
  static final String LEAK = "LEAKED-PROVIDER-DETAIL";

  ProviderFixture provider;
  OpenAiAdapter adapter;

  @BeforeEach
  void start() throws Exception {
    provider = new ProviderFixture();
    adapter = new OpenAiAdapter(Duration.ofMillis(800), Duration.ofMillis(800));
  }

  @AfterEach
  void stop() {
    provider.close();
  }

  private AiProviders.Connection conn(String base) {
    return new AiProviders.Connection(UUID.randomUUID(), "openai-compatible", base, KEY);
  }

  private AiProviderException failure(Reply reply) {
    provider.add(reply);
    return failure(conn(provider.base() + "/v1"));
  }

  private AiProviderException failure(AiProviders.Connection c) {
    AiProviderException e = catchThrowableOfType(AiProviderException.class,
        () -> adapter.chat(c, "m", null, "system", List.of(ProviderAdapter.Message.user("hi")), List.of(), 100));
    assertThat(e).as("a typed provider error").isNotNull();
    assertThat(e.getMessage()).doesNotContain(KEY).doesNotContain(LEAK).doesNotContain("1234");
    assertThat(e.getMessage()).matches("^[A-Z].*\\.$");
    return e;
  }

  @Test
  void statusCodesMapToTypedErrors() {
    assertThat(failure(Reply.json(401, "{\"error\":\"" + LEAK + " " + KEY + "\"}")).code()).isEqualTo("AI_PROVIDER_AUTH");
    assertThat(failure(Reply.json(403, "{\"error\":\"" + LEAK + "\"}")).code()).isEqualTo("AI_PROVIDER_AUTH");
    assertThat(failure(Reply.json(429, "{\"error\":\"" + LEAK + "\"}")).code()).isEqualTo("AI_PROVIDER_RATE_LIMITED");
    assertThat(failure(Reply.json(408, "")).code()).isEqualTo("AI_PROVIDER_TIMEOUT");
    assertThat(failure(Reply.json(504, "<html>" + LEAK + "</html>")).code()).isEqualTo("AI_PROVIDER_TIMEOUT");
    AiProviderException server = failure(Reply.json(500, "{\"error\":{\"message\":\"" + LEAK + "\"}}"));
    assertThat(server.code()).isEqualTo("AI_PROVIDER_ERROR");
    assertThat(server.getMessage()).contains("500");
    AiProviderException overloaded = failure(Reply.json(503, "{\"error\":{\"message\":\"" + LEAK + " rate limit in org_x\"}}"));
    assertThat(overloaded.code()).isEqualTo("AI_PROVIDER_ERROR");
    assertThat(overloaded.getMessage()).contains("unavailable or overloaded").contains("503").doesNotContain("org_x");
  }

  @Test
  void unusableBodiesAreProviderErrors() {
    assertThat(failure(Reply.raw(200, "text/html", "<html><body>" + LEAK + "</body></html>")).code()).isEqualTo("AI_PROVIDER_ERROR");
    assertThat(failure(Reply.json(200, "")).code()).isEqualTo("AI_PROVIDER_ERROR");
    assertThat(failure(Reply.json(200, "{\"choices\":[{\"message\":{\"content\":\"" + LEAK)).getMessage()).contains("not valid JSON");
    assertThat(failure(Reply.json(200, "[1,2]")).getMessage()).contains("not a JSON object");
    assertThat(failure(Reply.json(200, "{\"id\":\"x\"}")).getMessage()).contains("no reply");
    assertThat(failure(Reply.json(200, "{\"choices\":[]}")).getMessage()).contains("no reply");
    assertThat(failure(Reply.json(200, "{\"error\":{\"message\":\"" + LEAK + "\",\"type\":\"server_error\"}}")).getMessage())
        .contains("an error instead of a reply");
    assertThat(failure(Reply.json(200, "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"\"}}]}")).getMessage())
        .contains("empty answer");
    assertThat(failure(Reply.json(200, "{\"choices\":[{\"finish_reason\":\"stop\"}]}")).getMessage()).contains("no reply");
  }

  @Test
  void anOversizedAnswerIsRefused() {
    String big = "{\"choices\":[{\"message\":{\"content\":\"" + "x".repeat(HttpJson.MAX_RESPONSE_BYTES) + "\"}}]}";
    assertThat(failure(Reply.json(200, big)).getMessage()).contains("too large");
  }

  @Test
  void aSlowProviderTimesOut() {
    provider.add(new Reply(200, Map.of("Content-Type", "application/json"), "{}".getBytes(), 3000));
    assertThat(failure(conn(provider.base() + "/v1")).code()).isEqualTo("AI_PROVIDER_TIMEOUT");
  }

  @Test
  void anUnreachableHostIsUnreachable() throws Exception {
    int port;
    try (ServerSocket s = new ServerSocket(0)) {
      port = s.getLocalPort();
    }
    assertThat(failure(conn("http://127.0.0.1:" + port + "/v1")).code()).isEqualTo("AI_PROVIDER_UNREACHABLE");
  }

  @Test
  void aRedirectIsNotFollowedSoTheKeyStaysHome() throws Exception {
    try (ProviderFixture elsewhere = new ProviderFixture()) {
      elsewhere.add(Reply.json(200, "{\"choices\":[{\"message\":{\"content\":\"hi\"}}]}"));
      provider.add(new Reply(302, Map.of("Location", elsewhere.base() + "/v1/chat/completions"), new byte[0], 0));
      AiProviderException e = failure(conn(provider.base() + "/v1"));
      assertThat(e.code()).isEqualTo("AI_PROVIDER_ERROR");
      assertThat(e.getMessage()).contains("redirect");
      assertThat(elsewhere.requests).as("the key never reached the redirect target").isEmpty();
    }
  }

  @Test
  void theRequestAsksForANonStreamedAnswer() {
    provider.add(Reply.json(200, "{\"choices\":[{\"message\":{\"content\":\"hello\"}}],\"usage\":{\"total_tokens\":3}}"));
    ProviderAdapter.Reply r = adapter.chat(conn(provider.base() + "/v1"), "m", null, "system",
        List.of(ProviderAdapter.Message.user("hi")), List.of(), 100);
    assertThat(r.text()).isEqualTo("hello");
    assertThat(provider.requests.get(0).body()).contains("\"stream\":false");
    assertThat(provider.requests.get(0).headers().get("Authorization")).containsExactly("Bearer " + KEY);
  }
}
