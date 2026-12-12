package dev.mockrift.shared.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.mockrift.mocks.CallLog;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Calls received by a mock (and Sends), newest first. */
@RestController
@RequestMapping("/api/v1")
public class CallController {

  private static final ObjectMapper MAPPER = new ObjectMapper();
  private final CallLog calls;

  public CallController(CallLog calls) {
    this.calls = calls;
  }

  @GetMapping("/mocks/{mockId}/calls")
  public Map<String, Object> list(@PathVariable UUID mockId, @RequestParam(required = false) String endpointId,
      @RequestParam(required = false) String session, @RequestParam(defaultValue = "false") boolean unmatched,
      @RequestParam(defaultValue = "50") int limit) {
    List<Map<String, Object>> items = calls.forMock(mockId, endpointId, session, unmatched, Math.max(1, Math.min(limit, 200)))
        .stream().map(CallController::view).toList();
    return Map.of("items", items);
  }

  @GetMapping("/calls/{callId}")
  public Map<String, Object> get(@PathVariable UUID callId) {
    return calls.find(callId).map(CallController::view).orElseThrow(() -> ApiException.notFound("No such call."));
  }

  static Map<String, Object> view(CallLog.Entry e) {
    Map<String, Object> out = new java.util.LinkedHashMap<>();
    out.put("id", e.id());
    out.put("mockId", e.mockId());
    out.put("session", e.sessionKey());
    out.put("at", e.at().toString());
    out.put("method", e.method());
    out.put("path", e.path());
    out.put("status", e.status());
    out.put("durationMs", e.durationMs());
    out.put("matched", e.matched());
    out.put("preview", e.preview());
    out.put("endpointId", e.endpointId());
    out.put("responseId", e.responseId());
    out.put("revision", e.revision());
    out.put("scenarios", e.scenarios());
    out.put("explanation", e.explanation());
    out.put("request", MAPPER.convertValue(e.request(), Object.class));
    out.put("response", MAPPER.convertValue(e.response(), Object.class));
    return out;
  }
}
