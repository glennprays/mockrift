package dev.mockrift.simulation.state;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Compiles an endpoint's fault profile into the stub parameters read by {@link FaultExtension}. */
public final class FaultPlan {

  private FaultPlan() {}

  /**
   * Always a plan: runtime fault switches apply to every endpoint, with or without a revision-defined profile.
   * {@code steps} is empty when the revision defines no profile.
   */
  public static Map<String, Object> forEndpoint(JsonNode endpoint, UUID runId, UUID sandboxId, long seed,
      String endpointRef) {
    JsonNode faults = endpoint.get("faults");
    boolean hasProfile = faults != null && faults.isObject();
    boolean create = "create".equals(endpoint.path("entity").path("action").asText());
    Map<String, Object> plan = new LinkedHashMap<>();
    plan.put("runId", runId.toString());
    plan.put("sandboxId", sandboxId.toString());
    plan.put("endpointRef", endpointRef);
    plan.put("seed", seed);
    plan.put("mode", hasProfile ? faults.path("mode").asText() : "sequence");
    plan.put("repeat", hasProfile && faults.path("repeat").asBoolean(false));
    plan.put("create", create);
    List<Map<String, Object>> steps = new ArrayList<>();
    for (JsonNode s : hasProfile ? faults.path("steps") : com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.arrayNode()) {
      Map<String, Object> step = new LinkedHashMap<>();
      step.put("kind", s.path("kind").asText());
      if (s.has("status")) step.put("status", s.get("status").asInt());
      if (s.has("retryAfterSeconds")) step.put("retryAfterSeconds", s.get("retryAfterSeconds").asInt());
      if (s.has("delayMs")) step.put("delayMs", s.get("delayMs").asInt());
      if (s.has("commit")) step.put("commit", s.get("commit").asBoolean());
      step.put("weight", s.path("weight").asInt(1));
      steps.add(step);
    }
    plan.put("steps", steps);
    return plan;
  }
}
