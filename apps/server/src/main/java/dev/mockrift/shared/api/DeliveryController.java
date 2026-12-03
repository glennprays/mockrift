package dev.mockrift.shared.api;

import dev.mockrift.sandboxes.service.SandboxService;
import dev.mockrift.simulation.delivery.DeliveryRepository;
import dev.mockrift.simulation.delivery.DeliveryView;
import dev.mockrift.simulation.state.SimulationRun;
import dev.mockrift.simulation.state.SimulationRunRepository;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.http.HttpStatus;
import java.time.Clock;
import java.time.OffsetDateTime;
import dev.mockrift.simulation.delivery.SandboxSecretRepository;
import org.springframework.web.bind.annotation.RestController;

/** Callback events of the run serving a sandbox's published revision, with delivery state. Never exposes the signing secret. */
@RestController
@RequestMapping("/api/v1/sandboxes/{id}")
public class DeliveryController {

  public record DeliveryDto(
      String eventId, String eventType, String webhook, String entityType, String entityKey, String url,
      String status, int attempts, int maxAttempts, String occurredAt, String nextAttemptAt,
      String lastErrorCode, String lastOutcome, Integer lastResponseCode, int duplicates, int duplicatesSent) {}

  public record DeliveryListDto(InstanceController.RunDto run, List<DeliveryDto> items, long total) {}
  public record SigningSecretRequest(String secret) {}

  private final SandboxService sandboxes;
  private final SimulationRunRepository runs;
  private final DeliveryRepository deliveries;
  private final SandboxSecretRepository secrets;
  private final Clock clock;

  public DeliveryController(SandboxService sandboxes, SimulationRunRepository runs, DeliveryRepository deliveries,
      SandboxSecretRepository secrets, Clock clock) {
    this.sandboxes = sandboxes;
    this.runs = runs;
    this.deliveries = deliveries;
    this.secrets = secrets;
    this.clock = clock;
  }

  @PutMapping("/callback-signing-secret")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void setSigningSecret(@PathVariable UUID id, @RequestBody SigningSecretRequest request) {
    sandboxes.get(id);
    if (request.secret() == null || request.secret().isBlank() || request.secret().length() > 128) {
      throw ApiException.badRequest("BAD_REQUEST", "secret must be non-blank and at most 128 characters");
    }
    secrets.put(id, request.secret(), OffsetDateTime.now(clock));
  }

  @GetMapping("/deliveries")
  public DeliveryListDto deliveries(@PathVariable UUID id,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "20") int size) {
    sandboxes.get(id); // 404 when unknown
    if (page < 0 || size < 1 || size > 100) {
      throw ApiException.badRequest("BAD_REQUEST", "page must be >= 0 and size between 1 and 100");
    }
    SimulationRun run = runs.findActive(id).orElse(null);
    if (run == null) {
      return new DeliveryListDto(null, List.of(), 0);
    }
    List<DeliveryDto> items = deliveries.list(run.id(), page, size).stream().map(DeliveryController::toDto).toList();
    return new DeliveryListDto(
        new InstanceController.RunDto(run.id(), run.revision(), run.startedAt().toString()), items,
        deliveries.count(run.id()));
  }

  private static DeliveryDto toDto(DeliveryView v) {
    boolean waiting = "PENDING".equals(v.status());
    return new DeliveryDto(v.eventId(), v.eventType(), v.webhook(), v.entityType(), v.entityKey(), v.url(),
        v.status(), v.attempts(), v.maxAttempts(), v.occurredAt().toString(),
        waiting ? v.dueAt().toString() : null, v.lastErrorCode(), v.lastOutcome(), v.lastResponseCode(),
        v.duplicates(), v.duplicatesSent());
  }
}
