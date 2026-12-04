package dev.mockrift.simulation.state;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Compiles an endpoint's entity binding into the stub parameters the
 * listener's instance-state extension reads. The run id is part of the plan,
 * so a stub only ever writes into the run it was installed for.
 */
public final class EntityPlan {

  private EntityPlan() {}

  /**
   * Plan keys: runId, entityType, action; keyPathParam for read; initialState
   * and chain (from, to, afterMs) for create. Null when the endpoint has no
   * entity binding. The definition has passed validation, so the entity exists.
   */
  public static Map<String, Object> forEndpoint(JsonNode definition, JsonNode endpoint, UUID runId, UUID sandboxId,
      String endpointRef) {
    JsonNode binding = endpoint.get("entity");
    if (binding == null || !binding.isObject()) {
      return null;
    }
    String type = binding.path("type").asText();
    String action = binding.path("action").asText();

    Map<String, Object> plan = new LinkedHashMap<>();
    plan.put("runId", runId.toString());
    plan.put("sandboxId", sandboxId.toString());
    plan.put("entityType", type);
    plan.put("action", action);
    if ("read".equals(action)) {
      plan.put("keyPathParam", binding.path("keyPathParam").asText());
      return plan;
    }

    JsonNode entity = findEntity(definition, type);
    String initialState = entity.path("initialState").asText();
    plan.put("endpointRef", endpointRef == null ? "" : endpointRef);
    plan.put("idempotencyKey", binding.path("idempotencyKey").asText("optional"));
    plan.put("initialState", initialState);
    plan.put("chain", chain(definition, entity, initialState));
    return plan;
  }

  private static JsonNode findEntity(JsonNode definition, String type) {
    for (JsonNode entity : definition.path("entities")) {
      if (type.equals(entity.path("type").asText())) {
        return entity;
      }
    }
    throw new IllegalStateException("entity type '" + type + "' is not declared");
  }

  /** Resolves a transition's emits against the declared webhooks; null when it emits nothing. */
  private static Map<String, Object> emit(JsonNode definition, JsonNode emits) {
    if (!emits.isObject()) {
      return null;
    }
    String name = emits.path("webhook").asText();
    for (JsonNode hook : definition.path("webhooks")) {
      if (name.equals(hook.path("name").asText())) {
        JsonNode retry = hook.path("retry");
        int initial = retry.path("initialDelayMs").asInt(1000);
        Map<String, Object> emit = new LinkedHashMap<>();
        emit.put("webhook", name);
        emit.put("eventType", emits.path("eventType").asText());
        emit.put("url", hook.path("url").asText());
        emit.put("maxAttempts", retry.path("maxAttempts").asInt(5));
        emit.put("initialDelayMs", initial);
        emit.put("maxDelayMs", retry.path("maxDelayMs").asInt(Math.max(30000, initial)));
        emit.put("timeoutMs", retry.path("timeoutMs").asInt(5000));
        emit.put("duplicates", hook.path("duplicates").asInt(0));
        return emit;
      }
    }
    throw new IllegalStateException("webhook '" + name + "' is not declared");
  }

  /** Follows from -> to starting at the initial state; at most one step per state. */
  private static List<Map<String, Object>> chain(JsonNode definition, JsonNode entity, String initialState) {
    List<Map<String, Object>> steps = new ArrayList<>();
    int maxSteps = entity.path("states").size();
    String current = initialState;
    for (int i = 0; i < maxSteps; i++) {
      JsonNode next = null;
      for (JsonNode t : entity.path("transitions")) {
        if (current.equals(t.path("from").asText())) {
          next = t;
          break;
        }
      }
      if (next == null) {
        break;
      }
      Map<String, Object> step = new LinkedHashMap<>();
      step.put("from", current);
      step.put("to", next.path("to").asText());
      step.put("afterMs", next.path("afterMs").asLong());
      Map<String, Object> emit = emit(definition, next.path("emits"));
      if (emit != null) {
        step.put("emit", emit);
      }
      steps.add(step);
      current = next.path("to").asText();
    }
    return steps;
  }
}
