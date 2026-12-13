package dev.mockrift.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import dev.mockrift.ai.ProviderFixture.Reply;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Request and response fixtures for each adapter: arguments, grouped tool results, opaque vendor content replayed
 * unchanged, malformed answers. These are written from the public REST docs; they do not prove the real services
 * accept them (only the OpenAI-compatible path has a live check).
 */
class ProviderAdapterTests {

  static final ProviderAdapter.Tool TOOL = new ProviderAdapter.Tool("read_mock", "Read.",
      json("{\"type\":\"object\",\"properties\":{}}"));

  static JsonNode json(String s) {
    try {
      return HttpJson.MAPPER.readTree(s);
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  /** user, assistant with two calls, two results, then a closing user message. */
  static List<ProviderAdapter.Message> twoResults(JsonNode providerContent) {
    return List.of(
        ProviderAdapter.Message.user("look"),
        ProviderAdapter.Message.assistant("checking", List.of(
            new ProviderAdapter.ToolCall("c1", "read_mock", json("{}")),
            new ProviderAdapter.ToolCall("c2", "read_traffic", json("{\"limit\":3}"))), providerContent),
        ProviderAdapter.Message.tool("c1", "read_mock", "first"),
        ProviderAdapter.Message.tool("c2", "read_traffic", "second"),
        ProviderAdapter.Message.user("thanks"));
  }

  // ---- OpenAI-compatible ----

  @Test
  void openAiArgumentsMayBeAStringOrAnObjectAndMalformedOnesStayMalformed() {
    assertThat(OpenAiAdapter.parseArguments(json("\"{\\\"session\\\":\\\"t1\\\"}\"")).path("session").asText()).isEqualTo("t1");
    assertThat(OpenAiAdapter.parseArguments(json("{\"session\":\"t1\"}")).path("session").asText()).isEqualTo("t1");
    assertThat(OpenAiAdapter.parseArguments(json("\"\"")).isObject()).as("no arguments is an empty object").isTrue();
    assertThat(OpenAiAdapter.parseArguments(json("null")).isObject()).isTrue();
    assertThat(OpenAiAdapter.parseArguments(json("\"{\\\"session\\\":\"")).isObject()).as("truncated JSON is not {}").isFalse();
    assertThat(OpenAiAdapter.parseArguments(json("\"[1]\"")).isObject()).isFalse();
    assertThat(OpenAiAdapter.parseArguments(json("\"not json\"")).isObject()).isFalse();
    assertThat(OpenAiAdapter.parseArguments(json("[1]")).isObject()).isFalse();
  }

  @Test
  void openAiReplyWithToolCallsAndNoTextIsUsable() {
    ProviderAdapter.Reply r = OpenAiAdapter.parseReply(json("{\"choices\":[{\"message\":{\"content\":null,\"tool_calls\":["
        + "{\"id\":\"a\",\"type\":\"function\",\"function\":{\"name\":\"read_mock\",\"arguments\":\"{}\"}},"
        + "{\"id\":\"b\",\"type\":\"function\",\"function\":{\"name\":\"reset_session\",\"arguments\":{\"session\":\"x\"}}}]}}]}"));
    assertThat(r.text()).isEmpty();
    assertThat(r.calls()).extracting(ProviderAdapter.ToolCall::id).containsExactly("a", "b");
    assertThat(r.calls().get(1).argumentsValid()).isTrue();
  }

  // ---- Anthropic ----

  @Test
  void anthropicGroupsConsecutiveToolResultsInOneUserMessageInCallOrder() {
    JsonNode msgs = AnthropicAdapter.request("claude-x", null, "sys", twoResults(null), List.of(TOOL), 100).path("messages");
    assertThat(msgs).hasSize(4);
    assertThat(msgs.get(2).path("role").asText()).isEqualTo("user");
    assertThat(msgs.get(2).path("content")).hasSize(2);
    assertThat(msgs.get(2).path("content").get(0).path("tool_use_id").asText()).isEqualTo("c1");
    assertThat(msgs.get(2).path("content").get(1).path("tool_use_id").asText()).isEqualTo("c2");
    assertThat(msgs.get(3).path("content").asText()).isEqualTo("thanks");
  }

  @Test
  void anthropicReplaysThinkingBlocksUnchangedWithTheCallIdsTheAgentStored() throws Exception {
    try (ProviderFixture f = new ProviderFixture()) {
      f.add(Reply.json(200, "{\"content\":["
          + "{\"type\":\"thinking\",\"thinking\":\"plan\",\"signature\":\"sig-abc\"},"
          + "{\"type\":\"text\",\"text\":\"checking\"},"
          + "{\"type\":\"tool_use\",\"id\":\"toolu_1\",\"name\":\"read_mock\",\"input\":{}}],"
          + "\"usage\":{\"input_tokens\":2,\"output_tokens\":3}}"));
      AnthropicAdapter adapter = new AnthropicAdapter(Duration.ofSeconds(5), Duration.ofSeconds(5), f.base() + "/v1");
      AiProviders.Connection c = new AiProviders.Connection(UUID.randomUUID(), "anthropic", null, "k");
      ProviderAdapter.Reply r = adapter.chat(c, "claude-opus-4", ProviderAdapter.Effort.LOW, "sys",
          List.of(ProviderAdapter.Message.user("hi")), List.of(TOOL), 100);
      assertThat(r.text()).isEqualTo("checking");
      assertThat(r.tokens()).isEqualTo(5);
      assertThat(r.calls()).hasSize(1);
      assertThat(f.requests.get(0).path()).isEqualTo("/v1/messages");
      assertThat(json(f.requests.get(0).body()).path("thinking").path("budget_tokens").asInt()).isEqualTo(1024);

      // The agent may renumber the call; the replay keeps the thinking block byte for byte and uses the stored id.
      ProviderAdapter.Message stored = ProviderAdapter.Message.assistant(r.text(),
          List.of(new ProviderAdapter.ToolCall("call_fresh", "read_mock", json("{}"))), r.providerContent());
      JsonNode content = AnthropicAdapter.request("claude-opus-4", null, "sys", List.of(ProviderAdapter.Message.user("hi"), stored,
          ProviderAdapter.Message.tool("call_fresh", "read_mock", "ok")), List.of(TOOL), 100).path("messages").get(1).path("content");
      assertThat(content.get(0)).isEqualTo(json("{\"type\":\"thinking\",\"thinking\":\"plan\",\"signature\":\"sig-abc\"}"));
      assertThat(content.get(1).path("text").asText()).isEqualTo("checking");
      assertThat(content.get(2).path("id").asText()).isEqualTo("call_fresh");
    }
  }

  @Test
  void anthropicWithoutStoredContentRebuildsFromTextAndCalls() {
    JsonNode content = AnthropicAdapter.request("claude-x", null, "sys", twoResults(null), List.of(), 100).path("messages").get(1).path("content");
    assertThat(content).hasSize(3);
    assertThat(content.get(0).path("type").asText()).isEqualTo("text");
    assertThat(content.get(2).path("input").path("limit").asInt()).isEqualTo(3);
  }

  @Test
  void anthropicMalformedAnswersAreProviderErrors() {
    assertThatThrownBy(() -> AnthropicAdapter.parseReply(json("{\"type\":\"error\",\"error\":{\"message\":\"x\"}}")))
        .isInstanceOf(AiProviderException.class).hasMessageContaining("error instead of a reply");
    assertThatThrownBy(() -> AnthropicAdapter.parseReply(json("{\"content\":[]}")))
        .isInstanceOf(AiProviderException.class).hasMessageContaining("empty answer");
    assertThatThrownBy(() -> AnthropicAdapter.parseReply(json("{\"content\":[{\"type\":\"thinking\",\"thinking\":\"only\"}]}")))
        .isInstanceOf(AiProviderException.class).hasMessageContaining("empty answer");
  }

  // ---- Google ----

  @Test
  void googleGroupsFunctionResponsesAndDeclaresToolsWithJsonSchema() {
    JsonNode body = GoogleAdapter.request("gemini-x", null, "sys", twoResults(null), List.of(TOOL), 100);
    JsonNode contents = body.path("contents");
    assertThat(contents).hasSize(4);
    assertThat(contents.get(2).path("parts")).hasSize(2);
    assertThat(contents.get(2).path("parts").get(0).path("functionResponse").path("name").asText()).isEqualTo("read_mock");
    assertThat(contents.get(2).path("parts").get(1).path("functionResponse").path("name").asText()).isEqualTo("read_traffic");
    JsonNode decl = body.path("tools").get(0).path("functionDeclarations").get(0);
    assertThat(decl.has("parametersJsonSchema")).isTrue();
    assertThat(decl.has("parameters")).isFalse();
  }

  @Test
  void googleReplaysThoughtSignaturesAndGivesCallsWithoutIdsUniqueIds() throws Exception {
    try (ProviderFixture f = new ProviderFixture()) {
      f.add(Reply.json(200, "{\"candidates\":[{\"content\":{\"role\":\"model\",\"parts\":["
          + "{\"text\":\"thinking aloud\",\"thought\":true},"
          + "{\"functionCall\":{\"name\":\"read_mock\",\"args\":{}},\"thoughtSignature\":\"sig-1\"},"
          + "{\"functionCall\":{\"name\":\"read_traffic\",\"args\":{\"limit\":2}}}]}}],\"usageMetadata\":{\"totalTokenCount\":9}}"));
      GoogleAdapter adapter = new GoogleAdapter(Duration.ofSeconds(5), Duration.ofSeconds(5), f.base() + "/v1beta");
      AiProviders.Connection c = new AiProviders.Connection(UUID.randomUUID(), "google", null, "k");
      ProviderAdapter.Reply r = adapter.chat(c, "gemini-2.5-pro", null, "sys", List.of(ProviderAdapter.Message.user("hi")), List.of(TOOL), 100);
      assertThat(f.requests.get(0).path()).isEqualTo("/v1beta/models/gemini-2.5-pro:generateContent");
      assertThat(f.requests.get(0).headers().get("X-goog-api-key")).containsExactly("k");
      assertThat(r.text()).as("thought text is not the answer").isEmpty();
      assertThat(r.calls()).hasSize(2);
      assertThat(r.calls().get(0).id()).isNotEqualTo(r.calls().get(1).id()).startsWith("call_");

      ProviderAdapter.Message stored = ProviderAdapter.Message.assistant(r.text(), r.calls(), r.providerContent());
      JsonNode parts = GoogleAdapter.request("gemini-2.5-pro", null, "sys", List.of(ProviderAdapter.Message.user("hi"), stored,
          ProviderAdapter.Message.tool(r.calls().get(0).id(), "read_mock", "a"),
          ProviderAdapter.Message.tool(r.calls().get(1).id(), "read_traffic", "b")), List.of(TOOL), 100).path("contents").get(1).path("parts");
      assertThat(parts).hasSize(3);
      assertThat(parts.get(0)).isEqualTo(json("{\"text\":\"thinking aloud\",\"thought\":true}"));
      assertThat(parts.get(1).path("thoughtSignature").asText()).isEqualTo("sig-1");
      assertThat(parts.get(1).path("functionCall").path("name").asText()).isEqualTo("read_mock");
      assertThat(parts.get(2).path("functionCall").path("args").path("limit").asInt()).isEqualTo(2);
    }
  }

  @Test
  void googleMalformedAnswersAreProviderErrors() {
    assertThatThrownBy(() -> GoogleAdapter.parseReply(json("{\"promptFeedback\":{\"blockReason\":\"SAFETY\"}}")))
        .isInstanceOf(AiProviderException.class).hasMessageContaining("blocked");
    assertThatThrownBy(() -> GoogleAdapter.parseReply(json("{\"candidates\":[]}")))
        .isInstanceOf(AiProviderException.class).hasMessageContaining("no reply");
    assertThatThrownBy(() -> GoogleAdapter.parseReply(json("{\"candidates\":[{\"finishReason\":\"MAX_TOKENS\"}]}")))
        .isInstanceOf(AiProviderException.class).hasMessageContaining("empty answer");
  }

  @Test
  void aTranscriptWithoutProviderContentStillBuildsForEveryAdapter() {
    List<ProviderAdapter.Message> old = twoResults(null);
    assertThat(GoogleAdapter.request("g", null, "s", old, List.of(), 10).path("contents").get(1).path("parts")).hasSize(3);
    assertThat(AnthropicAdapter.request("a", null, "s", old, List.of(), 10).path("messages").get(1).path("content")).hasSize(3);
    // content written by one vendor is ignored by another
    List<ProviderAdapter.Message> foreign = twoResults(json("{\"anthropic\":[{\"type\":\"thinking\",\"thinking\":\"x\",\"signature\":\"s\"}]}"));
    assertThat(GoogleAdapter.request("g", null, "s", foreign, List.of(), 10).path("contents").get(1).path("parts").get(0).path("text").asText())
        .isEqualTo("checking");
  }
}
