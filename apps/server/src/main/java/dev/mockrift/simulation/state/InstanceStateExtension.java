package dev.mockrift.simulation.state;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.extension.ResponseDefinitionTransformerV2;
import com.github.tomakehurst.wiremock.extension.ResponseTransformerV2;
import com.github.tomakehurst.wiremock.extension.TemplateModelDataProviderExtension;
import com.github.tomakehurst.wiremock.http.HttpHeader;
import com.github.tomakehurst.wiremock.http.HttpHeaders;
import com.github.tomakehurst.wiremock.http.Response;
import com.github.tomakehurst.wiremock.http.ResponseDefinition;
import com.github.tomakehurst.wiremock.stubbing.ServeEvent;
import com.github.tomakehurst.wiremock.stubbing.SubEvent;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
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
 *
 * Idempotency-Key (ADR-0007): the definition phase claims the key with the
 * instance; the response phase runs after templating and before the stub
 * delay, stores the rendered first response, and on a replay swaps the stored
 * response in (never re-rendered, so stored text is not evaluated as a
 * template). The response phase must not throw: WireMock would answer with a
 * 500 page that includes the exception message.
 */
@Component
public class InstanceStateExtension
    implements ResponseDefinitionTransformerV2, ResponseTransformerV2, TemplateModelDataProviderExtension {

  public static final String NAME = "mockrift-instance-state";
  public static final String PLAN_PARAM = "mockriftInstance";
  static final String SUB_EVENT = "mockrift-instance";
  static final String IDEMPOTENCY_EVENT = "mockrift-idempotency";
  private static final int MAX_KEY_LENGTH = 64;
  private static final int MAX_IDEMPOTENCY_KEY_LENGTH = 255;
  private static final Set<String> UNSTORED_HEADERS = Set.of("matched-stub-id", "transfer-encoding", "content-length");
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final TypeReference<List<List<String>>> HEADER_PAIRS = new TypeReference<>() {};

  private static final Logger log = LoggerFactory.getLogger(InstanceStateExtension.class);

  private final InstanceService instances;
  private final int maxSnapshotBytes;
  private final dev.mockrift.simulation.faults.FaultSwitchService faults;
  private final TransitionWorker transitionWorker;

  public InstanceStateExtension(InstanceService instances,
      @Value("${mockrift.simulation.idempotency.max-snapshot-bytes:65536}") int maxSnapshotBytes,
      dev.mockrift.simulation.faults.FaultSwitchService faults, TransitionWorker transitionWorker) {
    this.faults = faults;
    this.transitionWorker = transitionWorker;
    this.instances = instances;
    this.maxSnapshotBytes = maxSnapshotBytes;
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
    for (SubEvent sub : event.getSubEvents()) {
      if (FaultExtension.SKIP_CREATE_EVENT.equals(sub.getType())) {
        // A fault profile says this request fails without committing: create nothing.
        return event.getResponseDefinition();
      }
    }
    String initialState = (String) plan.get("initialState");
    List<TransitionStep> steps = new ArrayList<>();
    for (Object o : (List<?>) plan.get("chain")) {
      Map<?, ?> m = (Map<?, ?>) o;
      TransitionEmit emit = null;
      if (m.get("emit") instanceof Map<?, ?> e) {
        emit = new TransitionEmit((String) e.get("webhook"), (String) e.get("eventType"), (String) e.get("url"),
            ((Number) e.get("maxAttempts")).intValue(), ((Number) e.get("initialDelayMs")).intValue(),
            ((Number) e.get("maxDelayMs")).intValue(), ((Number) e.get("timeoutMs")).intValue(),
            e.get("duplicates") instanceof Number d ? d.intValue() : 0);
      }
      steps.add(new TransitionStep((String) m.get("from"), (String) m.get("to"),
          ((Number) m.get("afterMs")).longValue(), emit));
    }
    InstanceService.IdempotencyRequest key = null;
    HttpHeader header = event.getRequest().getHeaders().getHeader("Idempotency-Key");
    if (!header.isPresent()) {
      if ("required".equals(plan.get("idempotencyKey"))) {
        return envelope(400, "IDEMPOTENCY_KEY_REQUIRED", "this endpoint requires an Idempotency-Key header", event);
      }
    } else {
      String value = header.values().size() == 1 ? header.values().get(0) : null;
      if (value == null || value.isBlank() || value.length() > MAX_IDEMPOTENCY_KEY_LENGTH) {
        return envelope(400, "IDEMPOTENCY_KEY_INVALID",
            "Idempotency-Key must be one non-empty value of at most 255 characters", event);
      }
      byte[] body = event.getRequest().getBody();
      key = new InstanceService.IdempotencyRequest(
          sha256Hex((plan.get("endpointRef") + "\n" + value).getBytes(StandardCharsets.UTF_8)),
          sha256Hex(concat((event.getRequest().getMethod().getName() + "\n" + event.getRequest().getUrl() + "\n")
              .getBytes(StandardCharsets.UTF_8), body == null ? new byte[0] : body)));
    }
    return switch (instances.create(runId, entityType, initialState, steps, key)) {
      case InstanceService.Created created -> {
        publish(event, created.instance());
        enqueueBeforeResponse(plan, runId, steps);
        if (created.recordId() != null) {
          event.appendSubEvent(IDEMPOTENCY_EVENT, Map.of("recordId", created.recordId().toString()));
        }
        yield event.getResponseDefinition();
      }
      case InstanceService.Replay replay -> {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("replay", true);
        data.put("status", replay.status());
        data.put("headers", replay.headersJson() == null ? "[]" : replay.headersJson());
        data.put("body", Base64.getEncoder().encodeToString(replay.body() == null ? new byte[0] : replay.body()));
        event.appendSubEvent(IDEMPOTENCY_EVENT, data);
        // like(...) keeps the transformer list so the response phase runs; the stub delay is dropped.
        yield ResponseDefinitionBuilder.like(event.getResponseDefinition()).withFixedDelay(null).withBody("").build();
      }
      case InstanceService.InProgress inProgress -> envelope(409, "IDEMPOTENCY_KEY_IN_PROGRESS",
          "a request with this Idempotency-Key is still in progress", event, Map.of("Retry-After", "1"));
      case InstanceService.KeyReused reused -> envelope(422, "IDEMPOTENCY_KEY_REUSED",
          "this Idempotency-Key was used with a different request", event, Map.of());
      case InstanceService.RunEnded ended ->
          envelope(409, "RUN_ENDED", "this revision is no longer being served", event);
      case InstanceService.LimitReached limit ->
          envelope(429, "INSTANCE_LIMIT_REACHED", "instance limit reached for this run", event);
    };
  }

  /**
   * Fault "webhook before response": when the switch is armed and the first transition has no delay and emits, that
   * transition is committed now, so its webhook event and delivery job exist durably before this response returns.
   * This is durable enqueue, not guaranteed network delivery: the delivery worker still sends it asynchronously.
   * Other transitions that happen to be due are committed too, which is what the worker would do next anyway.
   */
  private void enqueueBeforeResponse(Map<String, Object> plan, UUID runId, List<TransitionStep> steps) {
    if (steps.isEmpty() || steps.get(0).afterMs() != 0 || steps.get(0).emit() == null
        || !(plan.get("sandboxId") instanceof String sandboxId)) {
      return;
    }
    if (faults.isArmed(UUID.fromString(sandboxId), (String) plan.get("endpointRef"),
        dev.mockrift.simulation.faults.FaultSwitch.Kind.WEBHOOK_BEFORE_RESPONSE)
        && faults.fireWebhookSide(UUID.fromString(sandboxId),
            dev.mockrift.simulation.faults.FaultSwitch.Kind.WEBHOOK_BEFORE_RESPONSE, runId, 0L)) {
      transitionWorker.runOnce();
    }
  }

  @Override
  public Response transform(Response response, ServeEvent event) {
    try {
      Map<String, Object> data = null;
      for (SubEvent subEvent : event.getSubEvents()) {
        if (IDEMPOTENCY_EVENT.equals(subEvent.getType())) {
          data = subEvent.getData();
        }
      }
      if (data == null) {
        return response;
      }
      if (Boolean.TRUE.equals(data.get("replay"))) {
        List<HttpHeader> headers = new ArrayList<>();
        for (List<String> pair : JSON.readValue((String) data.get("headers"), HEADER_PAIRS)) {
          headers.add(new HttpHeader(pair.get(0), pair.get(1)));
        }
        headers.add(new HttpHeader("Idempotent-Replayed", "true"));
        return Response.Builder.like(response).but()
            .status(((Number) data.get("status")).intValue())
            .headers(new HttpHeaders(headers))
            .body(Base64.getDecoder().decode((String) data.get("body")))
            .build();
      }
      byte[] body = response.getBody();
      if (body.length > maxSnapshotBytes) {
        log.warn("idempotent response of {} bytes exceeds max-snapshot-bytes {}; storing without body",
            body.length, maxSnapshotBytes);
        body = new byte[0];
      }
      List<List<String>> pairs = new ArrayList<>();
      for (HttpHeader h : response.getHeaders().all()) {
        if (!UNSTORED_HEADERS.contains(h.key().toLowerCase(java.util.Locale.ROOT))) {
          for (String v : h.values()) {
            pairs.add(List.of(h.key(), v));
          }
        }
      }
      instances.storeResponse(UUID.fromString((String) data.get("recordId")), response.getStatus(),
          JSON.writeValueAsString(pairs), body);
      return response;
    } catch (Exception e) {
      log.error("idempotency response phase failed", e);
      return response;
    }
  }

  private static byte[] concat(byte[] a, byte[] b) {
    byte[] out = new byte[a.length + b.length];
    System.arraycopy(a, 0, out, 0, a.length);
    System.arraycopy(b, 0, out, a.length, b.length);
    return out;
  }

  private static String sha256Hex(byte[] input) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(input));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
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
    return envelope(status, code, message, event, Map.of());
  }

  private static ResponseDefinition envelope(int status, String code, String message, ServeEvent event,
      Map<String, String> extraHeaders) {
    ResponseDefinitionBuilder builder = new ResponseDefinitionBuilder()
        .withStatus(status)
        .withHeader("Content-Type", "application/json")
        .withBody("{\"error\":{\"code\":\"" + code + "\",\"message\":\"" + message
            + "\",\"requestId\":\"{{randomValue type='UUID'}}\"}}")
        .withTransformers("response-template");
    extraHeaders.forEach(builder::withHeader);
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
