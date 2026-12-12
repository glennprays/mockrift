package dev.mockrift.shared.api;

import dev.mockrift.mocks.CallLog;
import dev.mockrift.mocks.Traffic;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Traffic for all mocks or one: calls, state changes and webhooks, newest first (brief v2 section 9). */
@RestController
@RequestMapping("/api/v1/traffic")
public class TrafficV2Controller {

  public record Page(List<Traffic.Row> items, boolean hasMore, long retentionHours, List<String> sessions) {}

  private final Traffic traffic;
  private final CallLog calls;

  public TrafficV2Controller(Traffic traffic, CallLog calls) {
    this.traffic = traffic;
    this.calls = calls;
  }

  @GetMapping
  public Page feed(@RequestParam(required = false) UUID mockId, @RequestParam(required = false) String kind,
      @RequestParam(required = false) String session, @RequestParam(defaultValue = "false") boolean unmatched,
      @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
    if (page < 0 || size < 1 || size > 100) {
      throw ApiException.badRequest("BAD_REQUEST", "page must be >= 0 and size between 1 and 100");
    }
    String k = kind == null || kind.isBlank() || "all".equals(kind) ? null : kind;
    if (k != null && !List.of("call", "state", "webhook").contains(k)) {
      throw ApiException.badRequest("BAD_REQUEST", "kind must be call, state, webhook or all");
    }
    String s = session == null || session.isBlank() || "all".equals(session) ? null : session;
    List<Traffic.Row> rows = traffic.feed(mockId, k, s, unmatched, page, size);
    boolean more = rows.size() > size;
    return new Page(more ? rows.subList(0, size) : rows, more, traffic.retention().toHours(), traffic.sessions(mockId));
  }

  /** An unsaved endpoint definition built from a logged call, for "Create endpoint from this call". */
  @GetMapping("/{callId}/as-endpoint")
  public Map<String, Object> asEndpoint(@PathVariable UUID callId) {
    CallLog.Entry call = calls.find(callId).orElseThrow(() -> ApiException.notFound("No such call."));
    return Map.of("mockId", call.mockId(), "callId", call.id(), "source", call.method() + " " + call.path(),
        "endpoint", dev.mockrift.mocks.MockService.plain(traffic.asEndpoint(call)));
  }
}
