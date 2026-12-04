package dev.mockrift.simulation.log;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.extension.PostServeAction;
import com.github.tomakehurst.wiremock.stubbing.ServeEvent;
import dev.mockrift.sandboxes.domain.Sandbox;
import dev.mockrift.sandboxes.domain.SandboxRevision;
import dev.mockrift.sandboxes.domain.SandboxRevisionRepository;
import dev.mockrift.sandboxes.domain.SandboxRepository;
import dev.mockrift.simulation.service.ServingService;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Captures every served request against a known sandbox into mock_request_log.
 *
 * Redaction before persist: request Authorization/Cookie/Idempotency-Key/
 * Proxy-Authorization and response Set-Cookie headers are dropped; bodies are
 * capped at 16 KB with a "truncated" flag; header names are matched
 * case-insensitively.
 *
 * The listener resolves the sandbox by parsing /s/{slug}/… from the request URL
 * (mirrors ServingService routing). Insert runs synchronously in the serve
 * thread — bounded by the body cap and acceptable on a single local node (P1).
 * The stub metadata carries sandboxId + revision + endpointRef for matched
 * correlation (set by ServingService).
 */
@Component
public class RequestLogCapture {

  static final int MAX_BODY = 16 * 1024;

  private static final Set<String> REDACTED_REQUEST_HEADERS = Set.of(
      "AUTHORIZATION", "COOKIE", "IDEMPOTENCY-KEY", "PROXY-AUTHORIZATION");
  private static final Set<String> REDACTED_RESPONSE_HEADERS = Set.of("SET-COOKIE");

  private static final Logger log = LoggerFactory.getLogger(RequestLogCapture.class);
  private static final ObjectMapper MAPPER = new ObjectMapper();

  private final SandboxRepository sandboxes;
  private final SandboxRevisionRepository revisions;
  private final MockRequestLogRepository logs;

  private final java.time.Clock clock;

  public RequestLogCapture(SandboxRepository sandboxes,
      SandboxRevisionRepository revisions, MockRequestLogRepository logs, java.time.Clock clock) {
    this.sandboxes = sandboxes;
    this.revisions = revisions;
    this.logs = logs;
    this.clock = clock;
  }

  /** Global WireMock extension instance (registered in MockListenerConfiguration). */
  public PostServeAction action() {
    return new PostServeAction() {
      @Override
      public String getName() {
        return "mockrift-request-log";
      }

      /** Fires for EVERY served request (global action), matched or not. */
      @Override
      public void doGlobalAction(ServeEvent serveEvent, com.github.tomakehurst.wiremock.core.Admin admin) {
        try {
          capture(serveEvent);
        } catch (Exception e) {
          log.warn("request-log capture failed: {}", e.getMessage());
        }
      }
    };
  }

  void capture(ServeEvent serveEvent) {
    String url = serveEvent.getRequest().getUrl();
    UUID sandboxId = resolveSandboxId(url);
    if (sandboxId == null) {
      return; // /s/__health and other non-sandbox paths are not logged
    }

    MockRequestLog entry = new MockRequestLog();
    entry.sandboxId = sandboxId;

    JsonNode meta = serveEvent.getStubMapping() != null && serveEvent.getStubMapping().getMetadata() != null
        ? MAPPER.valueToTree(serveEvent.getStubMapping().getMetadata())
        : null;

    // WireMock's wasMatched is true even when only the NO_MATCH fallback stub
    // served the request; the fallback marker in stub metadata is authoritative.
    boolean servedByFallback = meta != null && meta.path("fallback").asBoolean(false);
    entry.matched = !servedByFallback;
    entry.method = serveEvent.getRequest().getMethod().getName();
    entry.url = url;
    entry.status = serveEvent.getResponse() != null ? serveEvent.getResponse().getStatus() : 0;
    entry.latencyMs = (int) Math.min(serveEvent.getTiming().getServeTime(), Integer.MAX_VALUE);
    entry.occurredAt = OffsetDateTime.now(clock);

    if (meta != null && entry.matched) {
      entry.revision = meta.path("revision").isInt() ? meta.path("revision").asInt() : null;
      entry.endpointRef = meta.hasNonNull("endpointRef") ? meta.path("endpointRef").asText() : null;
    }

    entry.requestJson = MAPPER.valueToTree(requestView(serveEvent)).toString();
    entry.responseJson = MAPPER.valueToTree(responseView(serveEvent)).toString();

    logs.insert(entry);
  }

  /** Resolves /s/{slug}/… to a sandbox id; null when not a sandbox request. */
  private UUID resolveSandboxId(String url) {
    if (!url.startsWith("/s/")) {
      return null;
    }
    String rest = url.substring(3);
    int slash = rest.indexOf('/');
    String slug = slash == -1 ? rest : rest.substring(0, slash);
    // strip query
    int q = slug.indexOf('?');
    if (q != -1) {
      slug = slug.substring(0, q);
    }
    if (slug.isEmpty() || "__health".equals(slug)) {
      return null;
    }
    return sandboxes.findBySlug(slug).map(Sandbox::getId).orElse(null);
  }

  Map<String, Object> requestView(ServeEvent serveEvent) {
    Map<String, Object> view = new HashMap<>();
    view.put("headers", redact(serveEvent.getRequest().getHeaders(), REDACTED_REQUEST_HEADERS));
    String body = serveEvent.getRequest().getBodyAsString() == null ? "" : serveEvent.getRequest().getBodyAsString();
    boolean truncated = body.length() > MAX_BODY;
    view.put("bodySnippet", truncated ? body.substring(0, MAX_BODY) : body);
    view.put("truncated", truncated);
    return view;
  }

  Map<String, Object> responseView(ServeEvent serveEvent) {
    Map<String, Object> view = new HashMap<>();
    view.put("headers", serveEvent.getResponse() != null
        ? redact(serveEvent.getResponse().getHeaders(), REDACTED_RESPONSE_HEADERS)
        : Map.of());
    String body = serveEvent.getResponse() != null && serveEvent.getResponse().getBodyAsString() != null
        ? serveEvent.getResponse().getBodyAsString() : "";
    boolean truncated = body.length() > MAX_BODY;
    view.put("bodySnippet", truncated ? body.substring(0, MAX_BODY) : body);
    view.put("truncated", truncated);
    for (com.github.tomakehurst.wiremock.stubbing.SubEvent sub : serveEvent.getSubEvents()) {
      if (dev.mockrift.simulation.state.FaultExtension.SUB_EVENT.equals(sub.getType())) {
        view.put("fault", sub.getData().get("kind"));
      }
    }
    return view;
  }

  /** Extension placeholder when capture deps are unavailable (never in practice). */
  public static final class NoopPostServeAction extends PostServeAction {
    @Override
    public String getName() {
      return "mockrift-request-log-noop";
    }
  }

  private Map<String, String> redact(com.github.tomakehurst.wiremock.http.HttpHeaders headers, Set<String> drop) {
    Map<String, String> out = new HashMap<>();
    if (headers == null) {
      return out;
    }
    for (com.github.tomakehurst.wiremock.http.HttpHeader h : headers.all()) {
      if (!drop.contains(h.key().toUpperCase(Locale.ROOT))) {
        out.put(h.key(), h.firstValue() == null ? "" : h.firstValue());
      }
    }
    return out;
  }
}
