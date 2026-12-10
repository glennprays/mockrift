package dev.mockrift.shared.api;

import com.fasterxml.jackson.databind.JsonNode;
import dev.mockrift.mocks.CallLog;
import dev.mockrift.mocks.Deliveries;
import dev.mockrift.mocks.Evaluator;
import dev.mockrift.mocks.MockExport;
import dev.mockrift.mocks.MockService;
import dev.mockrift.mocks.MockSessions;
import dev.mockrift.mocks.MockSnapshots;
import dev.mockrift.simulation.infrastructure.MockListenerConfiguration.ListenerPortHolder;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The CI API (brief v2 section 8): tests address a mock by its slug and a session by its key. Authenticated like the rest
 * of the management API (a CI token or the team session); the Activity trail names the token. Every call goes through
 * the same services as the UI.
 */
@RestController
@RequestMapping("/api/v1/mocks/by-slug/{slug}")
public class CiController {

  private static final int MAX_WAIT_SECONDS = 120;

  private final MockSnapshots snapshots;
  private final MockSessions sessions;
  private final CallLog calls;
  private final Deliveries deliveries;
  private final MockService mocks;
  private final MockExport export;
  private final ListenerPortHolder listener;

  public CiController(MockSnapshots snapshots, MockSessions sessions, CallLog calls, Deliveries deliveries, MockService mocks,
      MockExport export, ListenerPortHolder listener) {
    this.snapshots = snapshots;
    this.sessions = sessions;
    this.calls = calls;
    this.deliveries = deliveries;
    this.mocks = mocks;
    this.export = export;
    this.listener = listener;
  }

  private UUID mock(String slug) {
    return snapshots.head(slug).orElseThrow(() -> ApiException.notFound("No mock has the address " + slug + ".")).id();
  }

  private static String session(String key) {
    if (!Evaluator.validSessionKey(key)) {
      throw ApiException.badRequest("BAD_REQUEST", "That is not a valid session key.");
    }
    return key;
  }

  /** Clean data before a test. Resetting shared data needs {@code confirm=true}. */
  @PostMapping("/sessions/{key}/reset")
  public Map<String, Object> reset(@PathVariable String slug, @PathVariable String key, @RequestParam(defaultValue = "false") boolean confirm) {
    return sessions.reset(mock(slug), session(key), confirm);
  }

  /** Assert stored data: the records of one resource, by name, in this session. */
  @GetMapping("/sessions/{key}/records")
  public Map<String, Object> records(@PathVariable String slug, @PathVariable String key, @RequestParam String resource) {
    UUID id = mock(slug);
    JsonNode resourceItem = snapshots.current(snapshots.head(id).orElseThrow()).resources().values().stream()
        .filter(r -> r.path("name").asText().equalsIgnoreCase(resource)).findFirst()
        .orElseThrow(() -> ApiException.notFound("This mock has no resource called " + resource + "."));
    return Map.of("items", sessions.records(id, session(key), resourceItem.path("id").asText()));
  }

  /** Assert what the app called: calls in this session since a timestamp, oldest first. */
  @GetMapping("/sessions/{key}/calls")
  public Map<String, Object> calls(@PathVariable String slug, @PathVariable String key, @RequestParam(required = false) String since,
      @RequestParam(defaultValue = "100") int limit) {
    UUID id = mock(slug);
    OffsetDateTime from = null;
    if (since != null && !since.isBlank()) {
      try {
        from = OffsetDateTime.parse(since);
      } catch (java.time.format.DateTimeParseException e) {
        throw ApiException.badRequest("BAD_REQUEST", "since must be a timestamp such as 2026-01-01T12:00:00Z.");
      }
    }
    final OffsetDateTime cut = from;
    List<Map<String, Object>> items = calls.forMock(id, null, session(key), false, Math.max(1, Math.min(limit, 500))).stream()
        .filter(c -> cut == null || c.at().isAfter(cut))
        .sorted(java.util.Comparator.comparing(CallLog.Entry::at))
        .map(CallController::view).toList();
    return Map.of("items", items);
  }

  /** Long-poll until a delivery of this event succeeds; 408 with the deliveries seen when time runs out. */
  @GetMapping("/sessions/{key}/deliveries/wait")
  public ResponseEntity<Map<String, Object>> wait(@PathVariable String slug, @PathVariable String key, @RequestParam String event,
      @RequestParam(defaultValue = "30s") String timeout) throws InterruptedException {
    UUID id = mock(slug);
    String session = session(key);
    Duration limit = parseTimeout(timeout);
    List<Deliveries.DeliveryView> hits = deliveries.waitFor(id, session, event, limit);
    if (!hits.isEmpty()) {
      return ResponseEntity.ok(Map.of("items", hits));
    }
    List<Deliveries.DeliveryView> seen = deliveries.recent(id, 50).stream().filter(d -> d.session().equals(session)).toList();
    return ResponseEntity.status(HttpStatus.REQUEST_TIMEOUT).body(Map.of(
        "error", ApiError.of("TIMEOUT", "No delivery of " + event + " succeeded in " + timeout + " for the session " + session + "."),
        "seen", seen));
  }

  /** Export as a Postman collection (v2.1) or an OpenAPI 3 document. */
  @GetMapping(value = "/export", produces = MediaType.APPLICATION_JSON_VALUE)
  public ResponseEntity<Object> export(@PathVariable String slug, @RequestParam String format, HttpServletRequest request) {
    UUID id = mock(slug);
    JsonNode view = mocks.view(id);
    String base = listenerBase(request) + "/s/" + slug;
    JsonNode body = switch (format) {
      case "postman" -> export.postman(view, base);
      case "openapi" -> export.openApi(view, base);
      default -> throw ApiException.badRequest("BAD_REQUEST", "format must be postman or openapi.");
    };
    return ResponseEntity.ok().header("Content-Disposition", "attachment; filename=\"" + slug + "." + format + ".json\"")
        .body(MockService.plain(body));
  }

  private String listenerBase(HttpServletRequest request) {
    String host = request.getServerName();
    if (host.contains(":") && !host.startsWith("[")) {
      host = "[" + host + "]";
    }
    return request.getScheme() + "://" + host + ":" + listener.port();
  }

  static Duration parseTimeout(String text) {
    String t = text.trim().toLowerCase(java.util.Locale.ROOT);
    try {
      long n = Long.parseLong(t.replaceAll("[a-z]+$", ""));
      boolean ms = t.endsWith("ms");
      long seconds = ms ? n / 1000 : t.endsWith("m") ? n * 60 : n;
      if (n < 0 || seconds > MAX_WAIT_SECONDS) {
        throw new NumberFormatException();
      }
      return ms ? Duration.ofMillis(n) : Duration.ofSeconds(seconds);
    } catch (NumberFormatException e) {
      throw ApiException.badRequest("BAD_REQUEST", "timeout must be like 30s, 2m or 500ms, at most " + MAX_WAIT_SECONDS + " seconds.");
    }
  }
}
