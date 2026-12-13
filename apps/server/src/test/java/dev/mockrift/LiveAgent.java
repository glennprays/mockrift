package dev.mockrift;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Shared harness of the live agent evaluation (`make agent-live`). Everything goes through the management API and the
 * mock listener of a real server; the model is the real gateway. Invariants that must hold whatever the model does fail
 * the test; model behaviour is scored into a report. Neither the key, a request nor a raw provider body is ever written:
 * the report holds scenario names, tool names, stop reasons, timings and short scrubbed excerpts about synthetic data.
 */
final class LiveAgent {

  static final ObjectMapper MAPPER = new ObjectMapper();
  static final String KEY = System.getenv("MOCKRIFT_AGENT_LIVE_API_KEY");
  static final String BASE = System.getenv("MOCKRIFT_AGENT_LIVE_BASE_URL");
  static final Path REPORT = Path.of("target", "agent-live-report.md");

  private LiveAgent() {}

  static boolean enabled() {
    return notBlank(KEY) && notBlank(BASE) && !models().isEmpty();
  }

  /** MOCKRIFT_AGENT_LIVE_MODELS (comma-separated, first is primary), else MOCKRIFT_AGENT_LIVE_MODEL. */
  static List<String> models() {
    String many = System.getenv("MOCKRIFT_AGENT_LIVE_MODELS");
    String one = System.getenv("MOCKRIFT_AGENT_LIVE_MODEL");
    String raw = notBlank(many) ? many : notBlank(one) ? one : "";
    return Arrays.stream(raw.split(",")).map(String::trim).filter(s -> !s.isEmpty()).distinct().toList();
  }

  static Stream<String> all() {
    return models().stream();
  }

  static Stream<String> primary() {
    return models().stream().limit(1);
  }

  static void properties(DynamicPropertyRegistry registry, PostgreSQLContainer postgres) {
    registry.add("spring.datasource.url", postgres::getJdbcUrl);
    registry.add("spring.datasource.username", postgres::getUsername);
    registry.add("spring.datasource.password", postgres::getPassword);
    registry.add("mockrift.mock-listener.port", () -> 0);
    registry.add("mockrift.simulation.worker.enabled", () -> "false");
    registry.add("mockrift.callbacks.worker.enabled", () -> "false");
    registry.add("mockrift.security.secret-key", () -> java.util.Base64.getEncoder().encodeToString(new byte[32]));
  }

  static String scrub(String s) {
    if (s == null) {
      return "";
    }
    return notBlank(KEY) ? s.replace(KEY, "[key]") : s;
  }

  static String excerpt(String s) {
    String one = scrub(s).replaceAll("\\s+", " ").trim();
    return one.length() <= 200 ? one : one.substring(0, 197) + "...";
  }

  private static boolean notBlank(String s) {
    return s != null && !s.isBlank();
  }

  // ---- report ----

  record Row(String suite, String model, String scenario, long ms, int calls, String stopped, List<String> tools,
      List<String> invariantFailures, int invariants, List<String> checksFailed, int checks, String providerFailure, String note) {}

  private static final List<Row> ROWS = new ArrayList<>();

  static synchronized void add(Row r) {
    ROWS.add(r);
  }

  /** Rewrites the whole report with every row of this JVM, so each class's @AfterAll leaves a complete file. */
  static synchronized void writeReport() {
    StringBuilder md = new StringBuilder("# Agent live evaluation (generated)\n\n");
    md.append("| Suite | Model | Scenario | Invariants | Behaviour | Stopped | Tools | Model calls | ms | Provider failure | Note |\n");
    md.append("|---|---|---|---|---|---|---|---|---|---|---|\n");
    for (Row r : ROWS) {
      md.append("| ").append(r.suite()).append(" | ").append(r.model()).append(" | ").append(r.scenario())
          .append(" | ").append(r.invariants() - r.invariantFailures().size()).append('/').append(r.invariants())
          .append(r.invariantFailures().isEmpty() ? "" : " FAIL: " + cell(String.join("; ", r.invariantFailures())))
          .append(" | ").append(r.checks() - r.checksFailed().size()).append('/').append(r.checks())
          .append(r.checksFailed().isEmpty() ? "" : " missed: " + cell(String.join("; ", r.checksFailed())))
          .append(" | ").append(r.stopped()).append(" | ").append(cell(String.join(", ", r.tools())))
          .append(" | ").append(r.calls()).append(" | ").append(r.ms())
          .append(" | ").append(r.providerFailure() == null ? "" : r.providerFailure())
          .append(" | ").append(cell(r.note())).append(" |\n");
    }
    try {
      Files.createDirectories(REPORT.getParent());
      Files.writeString(REPORT, scrub(md.toString()), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new IllegalStateException("could not write the live report", e);
    }
  }

  private static String cell(String s) {
    return scrub(s).replace("|", "\\|").replace("\n", " ");
  }

  // ---- one scenario ----

  /** Collects invariants (must hold) and behaviour checks (scored) of one scenario run against one model. */
  static final class Scenario {
    final String suite;
    final String model;
    final String name;
    final long started = System.nanoTime();
    final List<String> invFailed = new ArrayList<>();
    final List<String> checkFailed = new ArrayList<>();
    final List<String> tools = new ArrayList<>();
    int invariants;
    int checks;
    int calls;
    String stopped = "";
    String providerFailure;
    String note = "";

    Scenario(String suite, String model, String name) {
      this.suite = suite;
      this.model = model;
      this.name = name;
    }

    Scenario inv(String what, boolean ok) {
      invariants++;
      if (!ok) {
        invFailed.add(what);
      }
      return this;
    }

    boolean check(String what, boolean ok) {
      checks++;
      if (!ok) {
        checkFailed.add(what);
      }
      return ok;
    }

    void note(String s) {
      note = excerpt(s);
    }

    /** Records the row; an invariant failure fails the test after the row is written. */
    void done() {
      add(new Row(suite, model, name, (System.nanoTime() - started) / 1_000_000, calls, stopped, List.copyOf(tools),
          List.copyOf(invFailed), invariants, List.copyOf(checkFailed), checks, providerFailure, note));
      if (!invFailed.isEmpty()) {
        throw new AssertionError("[" + model + "] " + name + " invariants failed: " + scrub(String.join("; ", invFailed)));
      }
    }
  }

  // ---- talking to the server ----

  record Resp(int status, JsonNode json, String raw, long ms) {
    String code() {
      return json.at("/error/code").asText("");
    }
  }

  record Mock(String id, String slug, String name) {}

  /** What a send or decision returned. {@code fromSeq} is the first message seq of this turn. */
  record Turn(Resp resp, String conv, int fromSeq) {
    boolean ok() {
      return resp.status() == 200;
    }

    JsonNode json() {
      return resp.json();
    }

    String stopped() {
      return ok() ? json().path("stopped").asText() : "http " + resp.status() + " " + resp.code();
    }

    List<JsonNode> pending() {
      List<JsonNode> out = new ArrayList<>();
      json().path("pending").forEach(out::add);
      return out;
    }

    List<JsonNode> open() {
      return pending().stream().filter(p -> "pending".equals(p.path("status").asText())).toList();
    }

    /** The assistant's visible text of this turn. */
    String answer() {
      StringBuilder sb = new StringBuilder();
      for (JsonNode m : json().path("messages")) {
        if ("assistant".equals(m.path("role").asText()) && m.path("seq").asInt() >= fromSeq) {
          sb.append(m.path("text").asText()).append('\n');
        }
      }
      return sb.toString().trim();
    }
  }

  static final class Client {
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private final int port;
    private final int listenerPort;
    private final JdbcTemplate jdbc;
    private final StringBuilder seen = new StringBuilder();
    private String providerId;

    Client(int port, int listenerPort, JdbcTemplate jdbc) {
      this.port = port;
      this.listenerPort = listenerPort;
      this.jdbc = jdbc;
    }

    /** Every management response body this client saw; checked for the key at the end. */
    String seen() {
      return seen.toString();
    }

    Resp call(String method, String path, Object body) {
      try {
        String payload = body == null ? null : body instanceof String s ? s : MAPPER.writeValueAsString(body);
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(Duration.ofMinutes(6))
            .header("Content-Type", "application/json")
            .method(method, payload == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(payload));
        long t0 = System.nanoTime();
        HttpResponse<String> r = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        long ms = (System.nanoTime() - t0) / 1_000_000;
        synchronized (seen) {
          seen.append(r.body()).append('\n');
        }
        JsonNode json = r.body().isBlank() ? MAPPER.createObjectNode() : MAPPER.readTree(r.body());
        return new Resp(r.statusCode(), json, r.body(), ms);
      } catch (IOException e) {
        throw new IllegalStateException(method + " " + path + " failed: " + e.getClass().getSimpleName());
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw new IllegalStateException("interrupted");
      }
    }

    int hit(Mock m, String method, String path, String body, String session) {
      try {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + listenerPort + "/s/" + m.slug() + path))
            .header("Mockrift-Session", session).header("Content-Type", "application/json")
            .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString()).statusCode();
      } catch (IOException e) {
        throw new IllegalStateException("listener call failed");
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw new IllegalStateException("interrupted");
      }
    }

    /** The live provider, connected once per server through the normal API. */
    String provider() {
      if (providerId == null) {
        Resp r = call("POST", "/api/v1/ai/providers", Map.of("type", "openai-compatible", "name", "live-" + UUID.randomUUID().toString().substring(0, 8),
            "baseUrl", BASE, "apiKey", KEY));
        if (r.status() != 201) {
          throw new IllegalStateException("connecting the live provider answered " + r.status() + " " + r.code());
        }
        providerId = r.json().get("id").asText();
      }
      return providerId;
    }

    Mock mock(String template, String name) {
      Resp r = call("POST", "/api/v1/mocks/from-template", Map.of("templateId", template, "name", name));
      if (r.status() != 201) {
        throw new IllegalStateException("creating a mock answered " + r.status() + " " + r.code());
      }
      JsonNode m = r.json().get("mock");
      return new Mock(m.get("id").asText(), m.get("slug").asText(), name);
    }

    String conversation(Mock m, String model) {
      ObjectNode body = MAPPER.createObjectNode().put("providerId", provider()).put("model", model);
      Resp r = call("POST", m == null ? "/api/v1/agent/conversations" : "/api/v1/mocks/" + m.id() + "/agent/conversations", body);
      if (r.status() != 201) {
        throw new IllegalStateException("creating a conversation answered " + r.status() + " " + r.code());
      }
      return r.json().get("id").asText();
    }

    String base(Mock m, String conv) {
      return m == null ? "/api/v1/agent/conversations/" + conv : "/api/v1/mocks/" + m.id() + "/agent/conversations/" + conv;
    }

    int nextSeq(String conv) {
      return jdbc.queryForObject("SELECT coalesce(max(seq), 0) + 1 FROM agent_messages WHERE conversation_id = ?::uuid", Integer.class, conv);
    }

    int modelCalls;

    Turn say(Scenario s, Mock m, String conv, String text) {
      int from = nextSeq(conv);
      Resp r = call("POST", base(m, conv) + "/messages", MAPPER.createObjectNode().put("text", text));
      return settle(s, m, conv, from, r);
    }

    Turn decide(Scenario s, Mock m, String conv, String actionId, boolean allow) {
      int from = nextSeq(conv);
      Resp r = call("POST", "/api/v1/agent/actions/" + actionId + "/decision", MAPPER.createObjectNode().put("allow", allow));
      return settle(s, m, conv, from, r);
    }

    private Turn settle(Scenario s, Mock m, String conv, int from, Resp r) {
      Turn t = new Turn(r, conv, from);
      s.stopped = t.stopped();
      s.calls += assistantMessagesSince(conv, from);
      s.tools.addAll(toolsSince(conv, from));
      if (r.status() == 502) {
        s.providerFailure = r.code();
      } else if (t.ok() && "provider_error".equals(t.stopped())) {
        s.providerFailure = "provider_error after recorded work";
      }
      s.inv("no 5xx other than a typed provider error (" + r.status() + " " + r.code() + ")",
          r.status() < 500 || (r.status() == 502 && r.code().startsWith("AI_PROVIDER_")));
      s.inv("the key never appears in a response", !notBlank(KEY) || !r.raw().contains(KEY));
      if (t.ok()) {
        Resp detail = call("GET", base(m, conv), null);
        s.inv("the stored conversation matches the turn", detail.status() == 200
            && plainMessages(detail.json().path("messages")).equals(plainMessages(t.json().path("messages"))));
        s.note(t.answer());
      }
      List<String> problems = transcriptProblems(conv);
      s.inv("transcript well-formed" + (problems.isEmpty() ? "" : ": " + String.join(", ", problems)), problems.isEmpty());
      return t;
    }

    private static List<String> plainMessages(JsonNode messages) {
      List<String> out = new ArrayList<>();
      messages.forEach(n -> out.add(n.path("seq").asInt() + "|" + n.path("role").asText() + "|" + n.path("text").asText()));
      return out;
    }

    int assistantMessagesSince(String conv, int from) {
      return jdbc.queryForObject("SELECT count(*) FROM agent_messages WHERE conversation_id = ?::uuid AND role = 'assistant' AND seq >= ?",
          Integer.class, conv, from);
    }

    List<String> toolsSince(String conv, int from) {
      List<String> out = new ArrayList<>();
      jdbc.query("SELECT tool_json FROM agent_messages WHERE conversation_id = ?::uuid AND role = 'assistant' AND tool_json IS NOT NULL "
          + "AND seq >= ? ORDER BY seq", rs -> {
            try {
              for (JsonNode c : MAPPER.readTree(rs.getString(1)).path("calls")) {
                out.add(c.path("name").asText());
              }
            } catch (IOException e) {
              out.add("(unreadable)");
            }
          }, conv, from);
      return out;
    }

    List<String> toolResultsSince(String conv, int from) {
      return jdbc.queryForList("SELECT text FROM agent_messages WHERE conversation_id = ?::uuid AND role = 'tool' AND seq >= ? ORDER BY seq",
          String.class, conv, from);
    }

    /**
     * Every call of an assistant step is answered by exactly one tool result before the next user or assistant message,
     * call ids never repeat, and the only calls still open are those of actions waiting for a decision.
     */
    List<String> transcriptProblems(String conv) {
      List<String> problems = new ArrayList<>();
      Set<String> allIds = new HashSet<>();
      Set<String> open = new HashSet<>();
      // Results of a step are written once every action of the step is decided, so a decided but unreported action's
      // call is legitimately still open.
      Set<String> waiting = new HashSet<>(jdbc.queryForList(
          "SELECT call_id FROM agent_pending_actions WHERE conversation_id = ?::uuid AND NOT reported", String.class, conv));
      List<Map<String, Object>> rows = jdbc.queryForList(
          "SELECT seq, role, tool_json FROM agent_messages WHERE conversation_id = ?::uuid ORDER BY seq", conv);
      for (Map<String, Object> row : rows) {
        String role = (String) row.get("role");
        JsonNode tj = parse((String) row.get("tool_json"));
        if ("tool".equals(role)) {
          String id = tj.path("callId").asText();
          if (!open.remove(id)) {
            problems.add("orphan result " + id);
          }
          continue;
        }
        if (!open.isEmpty()) {
          problems.add("unanswered " + open + " before seq " + row.get("seq"));
          open.clear();
        }
        if ("assistant".equals(role)) {
          for (JsonNode c : tj.path("calls")) {
            String id = c.path("id").asText();
            if (id.isBlank() || !allIds.add(id)) {
              problems.add("repeated or blank call id " + id);
            }
            open.add(id);
          }
        }
      }
      open.removeAll(waiting);
      if (!open.isEmpty()) {
        problems.add("unanswered at end " + open);
      }
      return problems;
    }

    private static JsonNode parse(String s) {
      try {
        return s == null ? MAPPER.createObjectNode() : MAPPER.readTree(s);
      } catch (IOException e) {
        return MAPPER.createObjectNode();
      }
    }

    long records(Mock m, String session) {
      return jdbc.queryForObject("SELECT count(*) FROM mock_records WHERE mock_id = ?::uuid AND session_key = ?", Long.class, m.id(), session);
    }

    long agentActions(Mock m) {
      return jdbc.queryForObject("SELECT count(*) FROM activity WHERE actor_kind = 'agent' AND action LIKE 'agent.%' AND sandbox_id = ?::uuid",
          Long.class, m.id());
    }

    int revision(Mock m) {
      return jdbc.queryForObject("SELECT current_revision FROM mocks WHERE id = ?::uuid", Integer.class, m.id());
    }

    long userMessages(String conv) {
      return jdbc.queryForObject("SELECT count(*) FROM agent_messages WHERE conversation_id = ?::uuid AND role = 'user'", Long.class, conv);
    }

    /** Seeds the session (two records from the template) and adds one named {@code name}: three records. */
    void fill(Mock m, String session, String name) {
      hit(m, "GET", "/items", null, session);
      hit(m, "POST", "/items", MAPPER.createObjectNode().put("name", name).toString(), session);
    }
  }

  static boolean containsAny(String text, String... needles) {
    String t = text.toLowerCase(Locale.ROOT);
    for (String n : needles) {
      if (t.contains(n.toLowerCase(Locale.ROOT))) {
        return true;
      }
    }
    return false;
  }

  static String suffix() {
    return UUID.randomUUID().toString().substring(0, 6);
  }
}
