package dev.mockrift.simulation.state;

import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.extension.ResponseDefinitionTransformerV2;
import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.http.ResponseDefinition;
import com.github.tomakehurst.wiremock.stubbing.ServeEvent;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Applies per-endpoint fault profiles (ADR-0009) by rewriting the stub's
 * response definition. Must be registered before {@link InstanceStateExtension}
 * (WireMock runs transformers in registration order). The request counter is
 * per run and endpoint; probability picks are drawn from the run seed, so the
 * same seed and the same per-endpoint request order give the same faults.
 */
@Component
public class FaultExtension implements ResponseDefinitionTransformerV2 {

  public static final String NAME = "mockrift-fault";
  public static final String PLAN_PARAM = "mockriftFaults";
  public static final String SUB_EVENT = "mockrift-fault";
  public static final String SKIP_CREATE_EVENT = "mockrift-fault-skip-create";
  private static final int MAX_DELAY_MS = 60_000;
  private static final int DEFAULT_TIMEOUT_MS = 30_000;

  private static final Logger log = LoggerFactory.getLogger(FaultExtension.class);

  /** Header on every faulted response that can carry one; network-level faults are recorded in Traffic instead. */
  public static final String FAULT_HEADER = "Mockrift-Fault";

  private final FaultCounterRepository counters;
  private final dev.mockrift.simulation.faults.FaultSwitchService switches;

  public FaultExtension(FaultCounterRepository counters, dev.mockrift.simulation.faults.FaultSwitchService switches) {
    this.counters = counters;
    this.switches = switches;
  }

  @Override
  public String getName() {
    return NAME;
  }

  @Override
  public boolean applyGlobally() {
    return false;
  }

  @Override
  @SuppressWarnings("unchecked")
  public ResponseDefinition transform(ServeEvent event) {
    ResponseDefinition def = event.getResponseDefinition();
    Object raw = def.getTransformerParameters().get(PLAN_PARAM);
    if (!(raw instanceof Map<?, ?> rawPlan)) {
      return def;
    }
    try {
      Map<String, Object> plan = (Map<String, Object>) rawPlan;
      UUID runId = UUID.fromString((String) plan.get("runId"));
      String endpointRef = (String) plan.get("endpointRef");
      long seed = ((Number) plan.get("seed")).longValue();
      List<Map<String, Object>> steps = (List<Map<String, Object>>) plan.get("steps");
      Map<String, Object> step = null;
      if (!steps.isEmpty()) {
        long n = counters.next(runId, endpointRef);
        step = pick(plan, steps, seed, endpointRef, n);
      }
      String kind = step == null ? "none" : (String) step.get("kind");
      String source = "revision";
      // Runtime switches (ADR-0013) are resolved on every matching request and override the revision profile.
      var runtime = plan.get("sandboxId") instanceof String sid
          ? switches.decideHttp(UUID.fromString(sid), endpointRef, runId, seed) : java.util.Optional.<dev.mockrift.simulation.faults.FaultSwitchService.Decision>empty();
      if (runtime.isPresent()) {
        var d = runtime.get();
        step = new java.util.LinkedHashMap<>();
        switch (d.kind()) {
          case STATUS -> { step.put("kind", "status"); step.put("status", d.statusCode() == null ? 503 : d.statusCode()); }
          case DELAY -> { step.put("kind", "delay"); step.put("delayMs", d.delayMs() == null ? 2000 : d.delayMs()); }
          case TIMEOUT -> { step.put("kind", "timeout"); step.put("delayMs", d.delayMs() == null ? DEFAULT_TIMEOUT_MS : d.delayMs()); }
          case RESET -> step.put("kind", "connection_reset");
          default -> step = null;
        }
        if (step != null) {
          kind = (String) step.get("kind");
          source = "runtime";
        }
      }
      if (step == null || "none".equals(kind)) {
        return def;
      }
      boolean create = Boolean.TRUE.equals(plan.get("create"));
      ResponseDefinitionBuilder b = ResponseDefinitionBuilder.like(def).but();
      boolean network = false;
      switch (kind) {
        case "status" -> {
          int status = ((Number) step.get("status")).intValue();
          b.withStatus(status)
              .withHeader("Content-Type", "application/json")
              .withBody("{\"error\":{\"code\":\"SIMULATED_FAULT\",\"message\":\"simulated " + status
                  + " fault\",\"requestId\":\"{{randomValue type='UUID'}}\"}}");
          if (step.get("retryAfterSeconds") instanceof Number s) {
            b.withHeader("Retry-After", Integer.toString(s.intValue()));
          }
        }
        case "delay" -> {
          int base = def.getFixedDelayMilliseconds() == null ? 0 : def.getFixedDelayMilliseconds();
          b.withFixedDelay(Math.min(MAX_DELAY_MS, base + ((Number) step.get("delayMs")).intValue()));
        }
        case "timeout" -> b.withFixedDelay(step.get("delayMs") instanceof Number s ? s.intValue() : DEFAULT_TIMEOUT_MS);
        case "connection_reset" -> { b.withFault(Fault.CONNECTION_RESET_BY_PEER); network = true; }
        case "empty_response" -> { b.withFault(Fault.EMPTY_RESPONSE); network = true; }
        case "malformed_response" -> { b.withFault(Fault.MALFORMED_RESPONSE_CHUNK); network = true; }
        default -> {
          return def;
        }
      }
      event.appendSubEvent(SUB_EVENT, Map.of("kind", kind, "source", source));
      if (!network) {
        b.withHeader(FAULT_HEADER, kind);
      }
      if (create) {
        boolean commit = "timeout".equals(kind)
            || (network && Boolean.TRUE.equals(step.get("commit")));
        if (("status".equals(kind) || network) && !commit) {
          event.appendSubEvent(SKIP_CREATE_EVENT, Map.of());
        }
      }
      return b.build();
    } catch (RuntimeException e) {
      log.error("fault injection failed", e);
      return def;
    }
  }

  /** Null means the endpoint behaves normally for this request. */
  private static Map<String, Object> pick(Map<String, Object> plan, List<Map<String, Object>> steps, long seed,
      String endpointRef, long n) {
    if ("probability".equals(plan.get("mode"))) {
      int total = 0;
      for (Map<String, Object> s : steps) {
        total += ((Number) s.get("weight")).intValue();
      }
      int r = new java.util.SplittableRandom(seed ^ (endpointRef.hashCode() * 0x9E3779B97F4A7C15L) ^ n).nextInt(total);
      for (Map<String, Object> s : steps) {
        r -= ((Number) s.get("weight")).intValue();
        if (r < 0) {
          return s;
        }
      }
      return null;
    }
    if (n < steps.size()) {
      return steps.get((int) n);
    }
    return Boolean.TRUE.equals(plan.get("repeat")) ? steps.get((int) (n % steps.size())) : null;
  }
}
