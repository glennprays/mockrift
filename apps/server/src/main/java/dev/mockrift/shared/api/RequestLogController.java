package dev.mockrift.shared.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.mockrift.sandboxes.service.SandboxService;
import dev.mockrift.simulation.log.MockRequestLog;
import dev.mockrift.simulation.log.MockRequestLogRepository;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Redacted request execution log for a sandbox. */
@RestController
@RequestMapping("/api/v1/sandboxes/{id}")
public class RequestLogController {

  public record RequestLogItem(
      long id, boolean matched, String endpointRef, String method, String url,
      int status, int latencyMs, String occurredAt,
      Map<String, Object> request, Map<String, Object> response) {}

  private final MockRequestLogRepository logs;
  private final SandboxService sandboxes;
  private final ObjectMapper mapper = new ObjectMapper();

  public RequestLogController(MockRequestLogRepository logs, SandboxService sandboxes) {
    this.logs = logs;
    this.sandboxes = sandboxes;
  }

  @GetMapping("/requests")
  public Map<String, Object> requests(@PathVariable UUID id,
      @RequestParam(required = false) Boolean matched,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "20") int size) {
    sandboxes.get(id); // 404 when unknown
    if (size < 1 || size > 100) {
      throw ApiException.badRequest("BAD_REQUEST", "size must be between 1 and 100");
    }
    List<RequestLogItem> items = new ArrayList<>();
    for (MockRequestLog e : logs.findBySandbox(id, matched, page, size)) {
      items.add(new RequestLogItem(
          e.getId(), e.isMatched(), e.getEndpointRef(), e.getMethod(), e.getUrl(),
          e.getStatus(), e.getLatencyMs(), e.getOccurredAt() == null ? null : e.getOccurredAt().toString(),
          readJson(e.getRequestJson()), readJson(e.getResponseJson())));
    }
    return Map.of("items", items, "total", logs.countBySandbox(id, matched));
  }

  private Map<String, Object> readJson(String json) {
    try {
      return mapper.readValue(json == null ? "{}" : json,
          mapper.getTypeFactory().constructMapType(Map.class, String.class, Object.class));
    } catch (Exception e) {
      return Map.of();
    }
  }
}
