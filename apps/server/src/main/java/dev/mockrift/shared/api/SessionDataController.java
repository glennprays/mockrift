package dev.mockrift.shared.api;

import dev.mockrift.mocks.MockSessions;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Sessions and their records for the Sessions tab and the resource's Records view. */
@RestController
@RequestMapping("/api/v1/mocks/{mockId}")
public class SessionDataController {

  public record ResetRequest(Boolean confirm) {}

  private final MockSessions sessions;

  public SessionDataController(MockSessions sessions) {
    this.sessions = sessions;
  }

  @GetMapping("/sessions")
  public Map<String, List<MockSessions.SessionInfo>> list(@PathVariable UUID mockId) {
    return Map.of("items", sessions.list(mockId));
  }

  @GetMapping("/sessions/{key}/records")
  public Map<String, Object> records(@PathVariable UUID mockId, @PathVariable String key, @RequestParam String resourceId) {
    return Map.of("items", sessions.records(mockId, key, resourceId));
  }

  @PostMapping("/sessions/{key}/reset")
  public Map<String, Object> reset(@PathVariable UUID mockId, @PathVariable String key, @RequestBody(required = false) ResetRequest req) {
    return sessions.reset(mockId, key, req != null && Boolean.TRUE.equals(req.confirm()));
  }
}
