package dev.mockrift.shared.api;

import dev.mockrift.mocks.Activations;
import dev.mockrift.mocks.LiveEvents;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** Scenarios for everyone, the status the bar shows, and the live event stream. */
@RestController
@RequestMapping("/api/v1")
public class ScenarioController {

  public record ActivationRequest(String until) {}

  private final Activations activations;
  private final LiveEvents live;

  public ScenarioController(Activations activations, LiveEvents live) {
    this.activations = activations;
    this.live = live;
  }

  @PostMapping("/mocks/{mockId}/scenarios/{scenarioId}/activation")
  public Activations.Active turnOn(@PathVariable UUID mockId, @PathVariable UUID scenarioId, @RequestBody(required = false) ActivationRequest req) {
    OffsetDateTime until = null;
    if (req != null && req.until() != null && !req.until().isBlank()) {
      try {
        until = OffsetDateTime.parse(req.until());
      } catch (java.time.format.DateTimeParseException e) {
        throw ApiException.badRequest("BAD_REQUEST", "until must be a timestamp such as 2026-01-01T12:00:00Z, or null.");
      }
    }
    return activations.turnOn(mockId, scenarioId.toString(), until);
  }

  @DeleteMapping("/mocks/{mockId}/scenarios/{scenarioId}/activation")
  public ResponseEntity<Void> turnOff(@PathVariable UUID mockId, @PathVariable UUID scenarioId) {
    activations.turnOff(mockId, scenarioId.toString());
    return ResponseEntity.noContent().build();
  }

  /** Everything that is on for everyone, for the status bar and the Scenarios page, on load. */
  @GetMapping("/status")
  public Map<String, Object> status() {
    List<Activations.Active> all = activations.all();
    return Map.of("scenarios", all, "now", OffsetDateTime.now().toString());
  }

  @GetMapping(value = "/events", produces = "text/event-stream")
  public Object events() {
    SseEmitter emitter = live.subscribe();
    if (emitter == null) {
      throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "TOO_MANY_SUBSCRIBERS", "Too many open event streams. Reload to try again.");
    }
    return emitter;
  }
}
