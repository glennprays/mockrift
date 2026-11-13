package dev.mockrift.shared.api;

import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Liveness probe per docs/architecture/03-api-contracts.md:
 * GET /api/v1/health -> 200 {"status":"UP"}
 */
@RestController
public class HealthController {

  @GetMapping("/api/v1/health")
  public Map<String, String> health() {
    return Map.of("status", "UP");
  }
}
