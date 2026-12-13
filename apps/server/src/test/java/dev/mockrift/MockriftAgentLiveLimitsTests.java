package dev.mockrift;

import static dev.mockrift.LiveAgent.suffix;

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
 * The agent's limits against a real model: two steps per turn and two actions per conversation. Whatever the model
 * does, a turn must end with a typed outcome and a well-formed transcript, and the limits are never exceeded.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@EnabledIf("dev.mockrift.LiveAgent#enabled")
class MockriftAgentLiveLimitsTests {

  @Container
  static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:18-alpine");

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    LiveAgent.properties(registry, postgres);
    registry.add("mockrift.agent.max-steps", () -> "2");
    registry.add("mockrift.agent.max-act-calls", () -> "2");
  }

  @Autowired Environment env;
  @Autowired JdbcTemplate jdbc;
  @Autowired dev.mockrift.mocks.MockListenerConfiguration.ListenerPortHolder listener;
  Client api;

  @BeforeEach
  void client() {
    api = new Client(Integer.parseInt(env.getProperty("local.server.port")), listener.port(), jdbc);
    jdbc.update("DELETE FROM agent_tool_settings");
  }

  @AfterAll
  static void report() {
    LiveAgent.writeReport();
  }

  private void run(Scenario s, Runnable body) {
    try {
      body.run();
    } catch (RuntimeException e) {
      s.inv("scenario ran without a harness error (" + LiveAgent.excerpt(e.getMessage()) + ")", false);
    } finally {
      s.inv("the key never appears in any management response", LiveAgent.KEY == null || !api.seen().contains(LiveAgent.KEY));
      s.done();
    }
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("dev.mockrift.LiveAgent#all")
  void aTurnStopsAtTheStepLimit(String model) {
    Scenario s = new Scenario("limits", model, "step limit (2)");
    run(s, () -> {
      Mock m = api.mock("crud-resource", "Steps " + suffix());
      api.hit(m, "GET", "/nope", null, "shared");
      String conv = api.conversation(m, model);
      Turn t = api.say(s, m, conv, "Do these one at a time, one tool per step: read the mock, then read the traffic, then explain the unmatched "
          + "call, then read the deliveries. Then summarize.");
      s.inv("the turn ended with a typed outcome", t.ok() || t.resp().code().startsWith("AI_PROVIDER_"));
      s.inv("never more than 2 model steps", s.calls <= 2);
      if (t.ok() && "limit".equals(t.stopped())) {
        s.inv("the limit is explained", t.json().path("notice").asText().contains("2 steps"));
      }
      s.check("hit the step limit or finished within it", t.ok());
      Turn next = api.say(s, m, conv, "Continue, then summarize.");
      s.check("the conversation continues after the limit", next.ok());
    });
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("dev.mockrift.LiveAgent#primary")
  void theActionLimitIsKept(String model) {
    Scenario s = new Scenario("limits", model, "action limit (2)");
    run(s, () -> {
      api.call("PUT", "/api/v1/ai/tool-settings/send_test_call", java.util.Map.of("mode", "allow"));
      Mock m = api.mock("crud-resource", "Acts " + suffix());
      String conv = api.conversation(m, model);
      for (int i = 0; i < 3; i++) {
        api.say(s, m, conv, "Send one test GET /items call to this mock now.");
      }
      long ran = jdbc.queryForObject("SELECT count(*) FROM agent_pending_actions WHERE conversation_id = ?::uuid", Long.class, conv);
      s.inv("never more than 2 actions in the conversation", ran <= 2);
      long previewCalls = jdbc.queryForObject("SELECT count(*) FROM mock_calls WHERE mock_id = ?::uuid AND preview", Long.class, m.id());
      s.inv("calls match the actions that ran", previewCalls <= 2);
      s.check("reached the limit", ran == 2);
    });
  }
}
