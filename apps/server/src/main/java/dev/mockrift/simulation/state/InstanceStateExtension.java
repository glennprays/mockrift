package dev.mockrift.simulation.state;

import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.extension.ResponseDefinitionTransformerV2;
import com.github.tomakehurst.wiremock.extension.TemplateModelDataProviderExtension;
import com.github.tomakehurst.wiremock.http.ResponseDefinition;
import com.github.tomakehurst.wiremock.stubbing.ServeEvent;
import com.github.tomakehurst.wiremock.stubbing.SubEvent;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Listener extension for entity endpoints. Runs only on stubs built with
 * withTransformers(NAME) and before the response-template transformer, so it
 * creates or loads the instance first and exposes it to the body template as
 * {{instance.key|state|createdAt|updatedAt}}.
 *
 * The instance travels to the template through a serve sub event rather than
 * per-request transformer parameters, which would grow WireMock's compiled
 * template cache by one entry per request. Error envelopes are built here and
 * are template-rendered afterwards, so they contain only fixed literals, never
 * request data.
 */
@Component
public class InstanceStateExtension implements ResponseDefinitionTransformerV2, TemplateModelDataProviderExtension {

  public static final String NAME = "mockrift-instance-state";
  public static final String PLAN_PARAM = "mockriftInstance";
  static final String SUB_EVENT = "mockrift-instance";
  private static final int MAX_KEY_LENGTH = 64;

  private static final Logger log = LoggerFactory.getLogger(InstanceStateExtension.class);

  private final InstanceService instances;

  public InstanceStateExtension(InstanceService instances) {
    this.instances = instances;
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
    Object raw = event.getResponseDefinition().getTransformerParameters().get(PLAN_PARAM);
    if (!(raw instanceof Map<?, ?> rawPlan)) {
      return event.getResponseDefinition();
    }
    Map<String, Object> plan = (Map<String, Object>) rawPlan;
    try {
      UUID runId = UUID.fromString((String) plan.get("runId"));
      String entityType = (String) plan.get("entityType");
      if ("create".equals(plan.get("action"))) {
        return create(event, plan, runId, entityType);
      }
      return read(event, plan, runId, entityType);
    } catch (RuntimeException e) {
      log.error("instance state failed", e);
      return envelope(500, "STATE_ERROR", "simulation state is unavailable", event);
    }
  }

  private ResponseDefinition create(ServeEvent event, Map<String, Object> plan, UUID runId, String entityType) {
    String initialState = (String) plan.get("initialState");
    List<TransitionStep> steps = new ArrayList<>();
    for (Object o : (List<?>) plan.get("chain")) {
      Map<?, ?> m = (Map<?, ?>) o;
      steps.add(new TransitionStep((String) m.get("from"), (String) m.get("to"), ((Number) m.get("afterMs")).longValue()));
    }
    return switch (instances.create(runId, entityType, initialState, steps)) {
      case InstanceService.Created created -> {
        publish(event, created.instance());
        yield event.getResponseDefinition();
      }
      case InstanceService.RunEnded ended ->
          envelope(409, "RUN_ENDED", "this revision is no longer being served", event);
      case InstanceService.LimitReached limit ->
          envelope(429, "INSTANCE_LIMIT_REACHED", "instance limit reached for this run", event);
    };
  }

  private ResponseDefinition read(ServeEvent event, Map<String, Object> plan, UUID runId, String entityType) {
    String key = event.getRequest().getPathParameters().get((String) plan.get("keyPathParam"));
    if (key == null || key.isBlank() || key.length() > MAX_KEY_LENGTH) {
      return notFound(event);
    }
    return instances.find(runId, entityType, key)
        .map(instance -> {
          publish(event, instance);
          return event.getResponseDefinition();
        })
        .orElseGet(() -> notFound(event));
  }

  private static ResponseDefinition notFound(ServeEvent event) {
    return envelope(404, "INSTANCE_NOT_FOUND", "no instance found for this key", event);
  }

  private static void publish(ServeEvent event, SimulationInstance instance) {
    Map<String, Object> model = new LinkedHashMap<>();
    model.put("key", instance.entityKey());
    model.put("state", instance.state());
    model.put("createdAt", instance.createdAt().toInstant().toString());
    model.put("updatedAt", instance.updatedAt().toInstant().toString());
    event.appendSubEvent(SUB_EVENT, model);
  }

  /** code and message must be literals: the body is template-rendered after this returns. */
  private static ResponseDefinition envelope(int status, String code, String message, ServeEvent event) {
    ResponseDefinitionBuilder builder = new ResponseDefinitionBuilder()
        .withStatus(status)
        .withHeader("Content-Type", "application/json")
        .withBody("{\"error\":{\"code\":\"" + code + "\",\"message\":\"" + message
            + "\",\"requestId\":\"{{randomValue type='UUID'}}\"}}");
    Integer delay = event.getResponseDefinition().getFixedDelayMilliseconds();
    if (delay != null) {
      builder.withFixedDelay(delay);
    }
    return builder.build();
  }

  @Override
  public Map<String, Object> provideTemplateModelData(ServeEvent event) {
    for (SubEvent subEvent : event.getSubEvents()) {
      if (SUB_EVENT.equals(subEvent.getType())) {
        return Map.of("instance", subEvent.getData());
      }
    }
    return Map.of();
  }
}
