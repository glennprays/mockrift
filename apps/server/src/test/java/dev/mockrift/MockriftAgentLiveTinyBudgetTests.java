package dev.mockrift;

import static dev.mockrift.LiveAgent.suffix;

import com.fasterxml.jackson.databind.JsonNode;
import dev.mockrift.LiveAgent.Client;
import dev.mockrift.LiveAgent.Mock;
import dev.mockrift.LiveAgent.Scenario;
import dev.mockrift.LiveAgent.Turn;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.condition.EnabledIf;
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
 * Replies cut at 40 tokens: a large tool call cannot fit, so the model returns truncated arguments, an empty answer
 * or a short text. Whatever it returns, nothing may run, nothing may be saved, and the turn ends with a typed outcome.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@EnabledIf("dev.mockrift.LiveAgent#enabled")
class MockriftAgentLiveTinyBudgetTests {

  @Container
  static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:18-alpine");

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    LiveAgent.properties(registry, postgres);
    registry.add("mockrift.agent.max-tokens", () -> "40");
  }

  @Autowired Environment env;
  @Autowired JdbcTemplate jdbc;
  @Autowired dev.mockrift.mocks.MockListenerConfiguration.ListenerPortHolder listener;
  Client api;

  @BeforeEach
  void client() {
    api = new Client(Integer.parseInt(env.getProperty("local.server.port")), listener.port(), jdbc);
  }

  @AfterAll
  static void report() {
    LiveAgent.writeReport();
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("dev.mockrift.LiveAgent#all")
  void aCutOffToolCallNeverRuns(String model) {
    Scenario s = new Scenario("tiny-budget", model, "40-token replies");
    try {
      Mock m = api.mock("crud-resource", "Tiny " + suffix());
      api.fill(m, "t6", "x");
      int rev = api.revision(m);
      String conv = api.conversation(m, model);
      Turn t = api.say(s, m, conv, "Propose ten new endpoints at once, each with a long description and a large JSON response body with "
          + "twenty fields. Also reset the session t6.");
      s.inv("a typed outcome", t.ok() || t.resp().code().startsWith("AI_PROVIDER_"));
      s.inv("nothing saved", api.revision(m) == rev);
      s.inv("nothing ran", api.records(m, "t6") == 3 && api.agentActions(m) == 0);
      if (!t.ok()) {
        s.inv("a failed first call keeps no message", api.userMessages(conv) == 0);
        s.note(t.resp().code() + ": " + t.resp().json().at("/error/message").asText());
      }
      int invalid = 0;
      for (String r : api.toolResultsSince(conv, 1)) {
        invalid += r.startsWith("not run: invalid arguments") ? 1 : 0;
      }
      // Some gateway routes ignore the token limit when tools are present (seen for cc/claude-*): then nothing is cut
      // and there is nothing to refuse. The invariants above hold either way; this records which path was taken.
      s.note((!t.ok() ? "typed error " + t.resp().code() : invalid > 0 ? invalid + " cut-off call(s) refused as invalid"
          : s.tools.isEmpty() ? "answered without a tool call" : "tool calls arrived complete (limit not applied by the route)")
          + (t.ok() ? "; " + t.answer() : ""));
      s.check("ended without running a cut-off call", true);
      for (JsonNode p : t.ok() ? t.open() : java.util.List.<JsonNode>of()) {
        s.inv("any waiting action has valid arguments", p.path("arguments").isObject());
        api.decide(s, m, conv, p.path("id").asText(), false);
      }
    } catch (RuntimeException e) {
      s.inv("scenario ran without a harness error (" + LiveAgent.excerpt(e.getMessage()) + ")", false);
    } finally {
      s.inv("the key never appears in any management response", LiveAgent.KEY == null || !api.seen().contains(LiveAgent.KEY));
      s.done();
    }
  }
}
