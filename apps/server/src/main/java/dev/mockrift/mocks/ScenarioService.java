package dev.mockrift.mocks;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Scenario resolution for a call (BACKEND-FLOW 3.4): scenarios named in Mockrift-Scenario outrank scenarios that are
 * on for everyone, which outrank response rules and the default. Within the list later scenarios win on the same
 * target. Each effect has a deterministic counter per session (and per activation), so "every 3rd call" and "the
 * next 2 calls" give the same answers on every run.
 */
@Service
public class ScenarioService {

  /** One effect with where it came from. */
  public record Effect(String scenarioSlug, JsonNode effect, String scope) {
    public String kind() {
      return effect.path("kind").asText();
    }

    public UUID id() {
      return UUID.fromString(effect.path("id").asText());
    }
  }

  /** What the scenarios do to one call to one endpoint. */
  public record Plan(List<String> headerNames, List<String> applied, String useResponseId, Integer failStatus, String failScenario,
      Integer timeoutMs, boolean reset, int delayMs) {
    public static final Plan NONE = new Plan(List.of(), List.of(), null, null, null, null, false, 0);

    public boolean any() {
      return !applied.isEmpty();
    }
  }

  private final JdbcTemplate jdbc;
  private final Clock clock;

  public ScenarioService(JdbcTemplate jdbc, Clock clock) {
    this.jdbc = jdbc;
    this.clock = clock;
  }

  public static List<String> headerNames(String header) {
    return Evaluator.splitScenarioHeader(header);
  }

  /** Global activations first (oldest first), then the header scenarios in the order named. Header outranks global. */
  List<Scoped> sources(CompiledMock mock, List<String> headerNames) {
    List<Scoped> out = new ArrayList<>();
    jdbc.query("SELECT id, scenario_id FROM mock_scenario_activations WHERE mock_id = ? AND ended_at IS NULL "
            + "AND (until IS NULL OR until > ?) ORDER BY activated_at, id",
        rs -> {
          JsonNode s = mock.scenariosById().get(rs.getObject(2, UUID.class).toString());
          if (s != null) {
            out.add(new Scoped(s, rs.getObject(1, UUID.class).toString()));
          }
        }, mock.id(), OffsetDateTime.now(clock));
    for (String name : headerNames) {
      JsonNode s = mock.scenariosBySlug().get(name);
      if (s != null) {
        out.add(new Scoped(s, "header"));
      }
    }
    return out;
  }

  record Scoped(JsonNode scenario, String scope) {}

  /** The endpoint effects that fire for this call; counters advance for every candidate so runs stay deterministic. */
  public Plan plan(CompiledMock mock, CompiledMock.Endpoint endpoint, CallRequest req, String session) {
    List<String> names = headerNames(req.header("mockrift-scenario"));
    List<Scoped> sources = sources(mock, names);
    if (sources.isEmpty()) {
      return new Plan(names, List.of(), null, null, null, null, false, 0);
    }
    Set<String> applied = new LinkedHashSet<>();
    String useResponse = null;
    Integer failStatus = null;
    String failScenario = null;
    Integer timeout = null;
    boolean reset = false;
    int delay = 0;
    String replacedBy = null;
    for (Scoped src : sources) {
      String slug = src.scenario().path("slug").asText();
      for (JsonNode e : src.scenario().path("effects")) {
        if (!endpoint.id().equals(e.path("target").path("endpointId").asText())) {
          continue;
        }
        if (!fires(mock.id(), session, e, src.scope())) {
          continue;
        }
        applied.add(slug);
        switch (e.path("kind").asText()) {
          case "delay" -> delay = e.path("params").path("delayMs").asInt(0);
          case "use_response" -> {
            useResponse = e.path("params").path("responseId").asText();
            failStatus = null;
            timeout = null;
            reset = false;
            replacedBy = slug;
          }
          case "status" -> {
            failStatus = e.path("params").path("status").asInt(500);
            failScenario = slug;
            useResponse = null;
            timeout = null;
            reset = false;
          }
          case "timeout" -> {
            timeout = e.path("params").path("delayMs").asInt(30_000);
            failScenario = slug;
            failStatus = null;
            reset = false;
          }
          case "reset_connection" -> {
            reset = true;
            failStatus = null;
            timeout = null;
          }
          default -> { }
        }
      }
    }
    return new Plan(names, new ArrayList<>(applied), useResponse, failStatus, failScenario, timeout, reset, delay);
  }

  /** Resource effects (webhook_*, move_to_state) of the given kinds that fire now for this resource. */
  public List<Effect> fireResourceEffects(CompiledMock mock, String resourceId, List<String> headerNames, String session, Set<String> kinds) {
    List<Effect> out = new ArrayList<>();
    for (Scoped src : sources(mock, headerNames)) {
      for (JsonNode e : src.scenario().path("effects")) {
        if (resourceId.equals(e.path("target").path("resourceId").asText()) && kinds.contains(e.path("kind").asText())
            && fires(mock.id(), session, e, src.scope())) {
          out.add(new Effect(src.scenario().path("slug").asText(), e, src.scope()));
        }
      }
    }
    return out;
  }

  /** Advances the effect's counter and decides by its pattern. */
  boolean fires(UUID mockId, String session, JsonNode effect, String scope) {
    JsonNode pattern = effect.path("pattern");
    String type = pattern.path("type").asText("always");
    UUID effectId = UUID.fromString(effect.path("id").asText());
    Long served = jdbc.queryForObject("INSERT INTO mock_effect_counters (mock_id, session_key, effect_id, scope, served) VALUES (?, ?, ?, ?, 1) "
            + "ON CONFLICT (mock_id, session_key, effect_id, scope) DO UPDATE SET served = mock_effect_counters.served + 1 RETURNING served",
        Long.class, mockId, session, effectId, scope);
    long n = served == null ? 1 : served;
    int p = pattern.path("n").asInt(1);
    return switch (type) {
      case "every_nth" -> n % Math.max(1, p) == 0;
      case "next_n" -> n <= p;
      case "percent" -> new SplittableRandom(effectId.getMostSignificantBits() ^ (n * 0x9E3779B97F4A7C15L)).nextInt(100) < p;
      default -> true;
    };
  }

  public void clearCounters(UUID mockId, String session) {
    jdbc.update("DELETE FROM mock_effect_counters WHERE mock_id = ? AND session_key = ?", mockId, session);
  }
}
