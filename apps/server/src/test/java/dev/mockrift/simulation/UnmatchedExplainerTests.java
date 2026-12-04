package dev.mockrift.simulation;

import static org.assertj.core.api.Assertions.assertThat;

import dev.mockrift.simulation.log.UnmatchedExplainer;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class UnmatchedExplainerTests {

  private static final Map<String, Object> DEF = Map.of("endpoints", List.of(
      Map.of("method", "POST", "path", "/transfers",
          "match", Map.of("query", Map.of("mode", "fast"), "headers", Map.of("X-Tenant", "a"),
              "bodyJsonPath", Map.of("$.currency", "USD"))),
      Map.of("method", "GET", "path", "/transfers/{id}")));

  private static UnmatchedExplainer.Explanation explain(String method, String url, Map<String, String> headers, String body) {
    return UnmatchedExplainer.explain(DEF, "pay", method, url, headers, body);
  }

  @Test
  void namesTheClosestEndpointAndEveryRuleThatFailed() {
    var e = explain("POST", "/s/pay/transfers?mode=slow", Map.of(), "{\"currency\":\"EUR\"}");
    assertThat(e.closestEndpoint()).isEqualTo("POST /transfers");
    assertThat(e.reasons()).hasSize(3);
    assertThat(e.reasons().get(0)).contains("Query parameter mode must be fast, but it was slow");
    assertThat(String.join(" ", e.reasons())).contains("Header X-Tenant must be a, but it was missing");
    assertThat(String.join(" ", e.reasons())).contains("Body field $.currency");
  }

  @Test
  void aRuleThatHoldsIsNotReported() {
    var e = explain("POST", "/s/pay/transfers?mode=fast", Map.of("x-tenant", "a"), "{\"currency\":\"EUR\"}");
    assertThat(e.reasons()).hasSize(1).first().asString().contains("$.currency");
  }

  @Test
  void wrongMethodAndUnknownPathAreTold() {
    var wrongMethod = explain("DELETE", "/s/pay/transfers/7", Map.of(), null);
    assertThat(wrongMethod.closestEndpoint()).isEqualTo("GET /transfers/{id}");
    assertThat(wrongMethod.reasons().get(0)).contains("answers GET").contains("was DELETE");

    var unknown = explain("GET", "/s/pay/nothing", Map.of(), null);
    assertThat(unknown.closestEndpoint()).isNull();
    assertThat(unknown.reasons().get(0)).contains("/nothing");
  }

  @Test
  void noPublishedRevisionIsSaidPlainly() {
    var e = UnmatchedExplainer.explain(null, "pay", "GET", "/s/pay/x", Map.of(), null);
    assertThat(e.reasons().get(0)).contains("no published revision");
  }
}
