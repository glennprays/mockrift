package dev.mockrift.shared.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.mockrift.sandboxes.domain.Sandbox;
import dev.mockrift.sandboxes.domain.SandboxRevision;
import dev.mockrift.sandboxes.domain.SandboxRevisionRepository;
import dev.mockrift.sandboxes.service.SandboxService;
import dev.mockrift.simulation.delivery.CallbackHostPolicy;
import dev.mockrift.simulation.delivery.CallbackSigner;
import dev.mockrift.simulation.delivery.DeliveryRepository;
import dev.mockrift.simulation.log.MockRequestLog;
import dev.mockrift.simulation.log.MockRequestLogRepository;
import dev.mockrift.simulation.log.TrafficRepository;
import dev.mockrift.simulation.log.UnmatchedExplainer;
import dev.mockrift.simulation.delivery.SandboxSecretRepository;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** What happened across mocks: one feed, plus the detail behind a row. Read only. */
@RestController
@RequestMapping("/api/v1")
public class TrafficController {

  public record TrafficPage(List<TrafficRepository.Row> items, boolean hasMore, long retentionHours) {}

  public record Explanation(boolean matched, String closestEndpoint, List<String> reasons) {}

  public record AttemptDto(String attemptId, String startedAt, String outcome, Integer responseCode, Long durationMs,
      Map<String, String> headers) {}

  public record AttemptList(String eventId, String payload, List<AttemptDto> items) {}

  public record Receivers(List<String> allowedHosts) {}

  private static final ObjectMapper MAPPER = new ObjectMapper();

  private final TrafficRepository traffic;
  private final MockRequestLogRepository logs;
  private final SandboxService sandboxes;
  private final SandboxRevisionRepository revisions;
  private final DeliveryRepository deliveries;
  private final SandboxSecretRepository secrets;
  private final CallbackHostPolicy hosts;

  public TrafficController(TrafficRepository traffic, MockRequestLogRepository logs, SandboxService sandboxes,
      SandboxRevisionRepository revisions, DeliveryRepository deliveries, SandboxSecretRepository secrets,
      CallbackHostPolicy hosts) {
    this.traffic = traffic;
    this.logs = logs;
    this.sandboxes = sandboxes;
    this.revisions = revisions;
    this.deliveries = deliveries;
    this.secrets = secrets;
    this.hosts = hosts;
  }

  @GetMapping("/traffic")
  public TrafficPage feed(@RequestParam(required = false) UUID mockId, @RequestParam(required = false) String kind,
      @RequestParam(defaultValue = "false") boolean unmatched, @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "50") int size) {
    if (page < 0 || size < 1 || size > 100) {
      throw ApiException.badRequest("BAD_REQUEST", "page must be >= 0 and size between 1 and 100");
    }
    TrafficRepository.Kind k = null;
    if (kind != null && !kind.isBlank() && !"all".equals(kind)) {
      try {
        k = TrafficRepository.Kind.of(kind);
      } catch (IllegalArgumentException e) {
        throw ApiException.badRequest("BAD_REQUEST", "kind must be call, state, webhook or all");
      }
    }
    if (mockId != null) {
      sandboxes.get(mockId);
    }
    List<TrafficRepository.Row> rows = traffic.feed(mockId, k, unmatched, page, size);
    boolean more = rows.size() > size;
    return new TrafficPage(more ? rows.subList(0, size) : rows, more, traffic.retention().toHours());
  }

  /** Why one recorded call did or did not match, judged against the mock's live revision. */
  @GetMapping("/sandboxes/{id}/requests/{requestId}/explanation")
  public Explanation explain(@PathVariable UUID id, @PathVariable long requestId) {
    Sandbox mock = sandboxes.get(id);
    MockRequestLog entry = logs.findOne(id, requestId)
        .orElseThrow(() -> ApiException.notFound("request " + requestId + " not found"));
    if (entry.isMatched()) {
      return new Explanation(true, entry.getEndpointRef(), List.of());
    }
    SandboxRevision live = revisions.findFirstBySandboxIdAndStatusOrderByRevisionDesc(id, SandboxRevision.STATUS_PUBLISHED)
        .orElse(null);
    Map<String, Object> request = read(entry.getRequestJson());
    Map<String, String> headers = new LinkedHashMap<>();
    if (request.get("headers") instanceof Map<?, ?> h) {
      h.forEach((k, v) -> headers.put(String.valueOf(k), String.valueOf(v)));
    }
    String body = request.get("bodySnippet") instanceof String s ? s : null;
    UnmatchedExplainer.Explanation e = UnmatchedExplainer.explain(live == null ? null : live.definitionAsMap(),
        mock.getSlug(), entry.getMethod(), entry.getUrl(), headers, body);
    return new Explanation(false, e.closestEndpoint(), e.reasons());
  }

  /**
   * Every attempt of one webhook event with the headers the receiver saw. The signature is recomputed from the mock's
   * current secret, so it equals what was sent unless the secret was changed since.
   */
  @GetMapping("/sandboxes/{id}/deliveries/{eventId}/attempts")
  public AttemptList attempts(@PathVariable UUID id, @PathVariable String eventId) {
    sandboxes.get(id);
    List<DeliveryRepository.AttemptView> attempts = deliveries.attempts(id, eventId);
    if (attempts.isEmpty()) {
      throw ApiException.notFound("event " + eventId + " has no attempts on this mock");
    }
    String secret = secrets.find(id).orElse(null);
    String payload = attempts.get(0).payload();
    List<AttemptDto> out = attempts.stream().map(a -> {
      String timestamp = Long.toString(a.startedAt().toEpochSecond());
      Map<String, String> headers = new LinkedHashMap<>();
      headers.put("Mockrift-Event-Id", a.eventId());
      headers.put("Mockrift-Attempt-Id", a.attemptId());
      headers.put("Mockrift-Timestamp", timestamp);
      if (secret != null) {
        headers.put("Mockrift-Signature", CallbackSigner.compute(secret, timestamp, payload));
      }
      return new AttemptDto(a.attemptId(), a.startedAt().toString(), a.outcome(), a.responseCode(), a.durationMs(), headers);
    }).toList();
    return new AttemptList(eventId, payload, out);
  }

  /** The hosts callbacks may be sent to. Set by the operator in server configuration; read only here. */
  @GetMapping("/receivers")
  public Receivers receivers() {
    return new Receivers(hosts.allowedHosts());
  }

  private static Map<String, Object> read(String json) {
    try {
      return MAPPER.readValue(json == null ? "{}" : json, MAPPER.getTypeFactory().constructMapType(Map.class, String.class, Object.class));
    } catch (Exception e) {
      return Map.of();
    }
  }
}
