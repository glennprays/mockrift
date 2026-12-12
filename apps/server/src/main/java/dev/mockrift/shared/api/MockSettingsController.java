package dev.mockrift.shared.api;

import com.fasterxml.jackson.databind.JsonNode;
import dev.mockrift.mocks.Deliveries;
import dev.mockrift.mocks.MockService;
import dev.mockrift.mocks.MockSettings;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Mock overview: URL facts, access key, signing secret, receivers and deliveries. */
@RestController
@RequestMapping("/api/v1/mocks/{mockId}")
public class MockSettingsController {

  public record AccessKeyRequest(Boolean require, Boolean rotate) {}

  private final MockSettings settings;
  private final MockService mocks;
  private final Deliveries deliveries;

  public MockSettingsController(MockSettings settings, MockService mocks, Deliveries deliveries) {
    this.settings = settings;
    this.mocks = mocks;
    this.deliveries = deliveries;
  }

  @GetMapping("/overview")
  public MockSettings.Overview overview(@PathVariable UUID mockId) {
    return settings.overview(mockId);
  }

  @PutMapping("/access-key")
  public Map<String, Object> accessKey(@PathVariable UUID mockId, @RequestBody AccessKeyRequest req) {
    return settings.setAccessKey(mockId, Boolean.TRUE.equals(req.require()), Boolean.TRUE.equals(req.rotate()));
  }

  /** Rotates the signing secret; the new value is returned once and never again. */
  @PostMapping("/signing-secret/rotate")
  public Map<String, String> rotate(@PathVariable UUID mockId) {
    return Map.of("signingSecret", mocks.rotateSigningSecret(mockId));
  }

  @GetMapping("/deliveries")
  public Map<String, List<Deliveries.DeliveryView>> deliveries(@PathVariable UUID mockId, @RequestParam(defaultValue = "50") int limit) {
    return Map.of("items", deliveries.recent(mockId, Math.max(1, Math.min(limit, 200))));
  }

  @GetMapping("/deliveries/{eventId}")
  public Map<String, Object> delivery(@PathVariable UUID mockId, @PathVariable String eventId) {
    JsonNode payload = deliveries.payload(mockId, eventId).orElseThrow(() -> ApiException.notFound("No such event."));
    return Map.of("eventId", eventId, "payload", MockService.plain(payload), "attempts", deliveries.attempts(mockId, eventId));
  }
}
