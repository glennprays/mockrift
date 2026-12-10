package dev.mockrift.mocks;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * Evaluates one call against a compiled mock: match by method and most specific path, pick the response, render
 * templates. Pure with respect to the database in this class; data, idempotency and scenario effects are layered on
 * by the services that call it. The same code serves the listener and Send (preview).
 */
@Component
public class Evaluator {

  private static final ObjectMapper MAPPER = new ObjectMapper();
  private static final JsonNodeFactory F = JsonNodeFactory.instance;

  private final DataEngine data;
  private final Idempotency idempotency;
  private final org.springframework.transaction.support.TransactionTemplate tx;

  public Evaluator(DataEngine data, Idempotency idempotency, org.springframework.transaction.support.TransactionTemplate tx) {
    this.data = data;
    this.idempotency = idempotency;
    this.tx = tx;
  }

  /** Steps 3 to 7 of BACKEND-FLOW 3: match, idempotency, data effect, response and render; one transaction. */
  public CallOutcome evaluate(CompiledMock mock, CallRequest req, String sessionKey) {
    Optional<CompiledMock.Match> match = mock.match(req.method(), req.path());
    if (match.isEmpty()) {
      return noMatch(mock, req, sessionKey);
    }
    CompiledMock.Endpoint endpoint = match.get().endpoint();
    boolean touchesData = !"none".equals(endpoint.json().path("data").path("action").asText("none"))
        || !"off".equals(endpoint.json().path("idempotency").path("mode").asText("off"));
    if (!touchesData || mock.id() == null || mock.revision() == 0) {
      return render(mock, endpoint, match.get().params(), req, sessionKey, null);
    }
    return tx.execute(status -> render(mock, endpoint, match.get().params(), req, sessionKey, idempotency));
  }

  private CallOutcome render(CompiledMock mock, CompiledMock.Endpoint endpoint, Map<String, String> params, CallRequest req,
      String sessionKey, Idempotency idem) {
    JsonNode body = parseBody(req);
    Idempotency.Decision decision = null;
    if (idem != null) {
      decision = idem.check(mock.id(), sessionKey, endpoint.json(), req);
      if (decision.kind() != Idempotency.Kind.NONE) {
        return with(decision.outcome(), endpoint.id(), sessionKey);
      }
    }
    Templates.Scope base = new Templates.Scope(req.method(), req.path(), req.headers(), req.query(), body, params, null, null);
    JsonNode response = pick(endpoint.json().path("responses"), req, body, params);
    DataEngine.Applied applied = idem == null ? new DataEngine.Applied(null, null, null)
        : data.apply(mock, endpoint, params, req, body, sessionKey, base);
    if (applied.early() != null) {
      return with(applied.early(), endpoint.id(), sessionKey);
    }
    Templates.Scope scope = new Templates.Scope(req.method(), req.path(), req.headers(), req.query(), body, params,
        applied.record(), applied.records());
    CallOutcome outcome = render(endpoint, response, scope, sessionKey, List.of());
    if (idem != null) {
      idem.store(mock.id(), sessionKey, endpoint.json(), decision, outcome);
    }
    return outcome;
  }

  private static CallOutcome with(CallOutcome o, String endpointId, String sessionKey) {
    return new CallOutcome(o.status(), o.headers(), o.body(), o.delayMs(), o.fault(), true, endpointId, o.responseId(),
        o.scenarios(), o.explanation(), sessionKey, o.callId());
  }

  /** First response whose rule matches, in list order; otherwise the default (no rule). */
  JsonNode pick(JsonNode responses, CallRequest req, JsonNode body, Map<String, String> params) {
    JsonNode fallback = null;
    for (JsonNode r : responses) {
      JsonNode rule = r.path("rule");
      if (rule.isNull() || rule.isMissingNode()) {
        fallback = fallback == null ? r : fallback;
        continue;
      }
      if (ruleMatches(rule, req, body, params)) {
        return r;
      }
    }
    return fallback != null ? fallback : responses.get(0);
  }

  static boolean ruleMatches(JsonNode rule, CallRequest req, JsonNode body, Map<String, String> params) {
    String name = rule.path("name").asText();
    String actual = switch (rule.path("source").asText()) {
      case "header" -> req.header(name);
      case "query" -> req.query().get(name);
      case "path" -> params.get(name);
      case "body" -> {
        JsonNode v = body == null ? null : Templates.walk(body, name);
        yield v == null || v.isNull() ? null : v.isValueNode() ? v.asText() : v.toString();
      }
      default -> null;
    };
    String expected = rule.path("value").asText("");
    return switch (rule.path("op").asText("equals")) {
      case "exists" -> actual != null;
      case "not_equals" -> actual == null || !actual.equals(expected);
      case "contains" -> actual != null && actual.contains(expected);
      default -> actual != null && actual.equals(expected);
    };
  }

  CallOutcome render(CompiledMock.Endpoint endpoint, JsonNode response, Templates.Scope scope, String sessionKey,
      List<String> scenarios) {
    Map<String, String> headers = new LinkedHashMap<>();
    response.path("headers").fields().forEachRemaining(e ->
        headers.put(e.getKey(), Templates.renderText(e.getValue().asText(), scope).replaceAll("[\\r\\n]", " ")));
    JsonNode bodyNode = response.get("body");
    byte[] out;
    if (bodyNode == null || bodyNode.isNull()) {
      out = new byte[0];
    } else if (bodyNode.isTextual()) {
      out = Templates.renderText(bodyNode.asText(), scope).getBytes(StandardCharsets.UTF_8);
      headers.putIfAbsent("Content-Type", "text/plain; charset=utf-8");
    } else {
      out = Templates.renderJson(bodyNode, scope).toString().getBytes(StandardCharsets.UTF_8);
      headers.putIfAbsent("Content-Type", "application/json");
    }
    return new CallOutcome(response.path("status").asInt(200), headers, out, response.path("delayMs").asInt(0),
        CallOutcome.Fault.NONE, true, endpoint.id(), response.path("id").asText(null), scenarios, null, sessionKey, null);
  }

  private CallOutcome noMatch(CompiledMock mock, CallRequest req, String sessionKey) {
    String message = "No endpoint matches " + req.method() + " " + req.path();
    Map<String, Object> explanation = new LinkedHashMap<>();
    explanation.put("summary", "no endpoint matched");
    mock.nearest(req.method(), req.path()).ifPresent(n -> {
      explanation.put("closest", n.endpoint().label());
      explanation.put("closestEndpointId", n.endpoint().id());
      explanation.put("reason", n.reason());
    });
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("error", "no_endpoint");
    body.put("message", message);
    if (explanation.containsKey("closest")) {
      body.put("closest", explanation.get("closest"));
    }
    Map<String, String> headers = new LinkedHashMap<>();
    headers.put("Content-Type", "application/json");
    byte[] bytes;
    try {
      bytes = MAPPER.writeValueAsBytes(body);
    } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
      throw new IllegalStateException(e);
    }
    return new CallOutcome(404, headers, bytes, 0, CallOutcome.Fault.NONE, false, null, null, List.of(), explanation,
        sessionKey, null);
  }

  /** A JSON body when the bytes parse as JSON, else null. */
  static JsonNode parseBody(CallRequest req) {
    if (req.body() == null || req.body().length == 0) {
      return null;
    }
    try {
      return MAPPER.readTree(req.body());
    } catch (java.io.IOException e) {
      return null;
    }
  }

  /** Names of the sessions allowed by {@link SessionRegistry}; kept here so every entry point shares one rule. */
  public static boolean validSessionKey(String key) {
    return key != null && key.matches("^[A-Za-z0-9._:-]{1,128}$");
  }

  static List<String> splitScenarioHeader(String header) {
    List<String> out = new ArrayList<>();
    if (header != null) {
      for (String part : header.split(",")) {
        String t = part.trim().toLowerCase(Locale.ROOT);
        if (!t.isEmpty() && !out.contains(t) && out.size() < 20) {
          out.add(t);
        }
      }
    }
    return out;
  }
}
