package dev.mockrift.shared.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.mockrift.mocks.CallRequest;
import dev.mockrift.mocks.Evaluator;
import dev.mockrift.mocks.MockService;
import dev.mockrift.mocks.PreviewService;
import dev.mockrift.shared.security.AccessFilter;
import dev.mockrift.shared.security.ActorContext;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Send from the editor: try an unsaved endpoint in the caller's private preview session. */
@RestController
@RequestMapping("/api/v1/preview")
public class PreviewController {

  public record PreviewCall(String method, String path, Map<String, String> headers, Map<String, String> query, Object body) {}

  public record PreviewRequest(String mockId, String endpointId, Object endpoint, PreviewCall request) {}

  private static final ObjectMapper MAPPER = new ObjectMapper();

  private final PreviewService preview;

  public PreviewController(PreviewService preview) {
    this.preview = preview;
  }

  @PostMapping
  public Map<String, Object> send(@RequestBody PreviewRequest req, HttpServletRequest http) {
    if (req.endpoint() == null || req.request() == null) {
      throw ApiException.badRequest("BAD_REQUEST", "Send the endpoint and the request to try.");
    }
    UUID mockId = req.mockId() == null || req.mockId().isBlank() ? null : parse(req.mockId());
    JsonNode endpoint = MockService.tree(req.endpoint());
    PreviewCall call = req.request();
    String method = call.method() == null ? "GET" : call.method().toUpperCase(Locale.ROOT);
    String path = call.path() == null || call.path().isBlank() ? "/" : call.path();
    Map<String, String> headers = new LinkedHashMap<>();
    if (call.headers() != null) {
      call.headers().forEach((k, v) -> headers.put(k.toLowerCase(Locale.ROOT), v));
    }
    byte[] body = call.body() == null ? new byte[0]
        : call.body() instanceof String s ? s.getBytes(StandardCharsets.UTF_8) : toBytes(call.body());
    if (body.length > 1_048_576) {
      throw new ApiException(org.springframework.http.HttpStatus.PAYLOAD_TOO_LARGE, "PAYLOAD_TOO_LARGE",
          "The request body is larger than 1 MiB.");
    }
    CallRequest request = new CallRequest(method, path, call.query() == null ? Map.of() : call.query(), headers, body);
    PreviewService.Result result = preview.preview(mockId, endpoint, req.endpointId(), request, owner(http));
    return PreviewService.view(result);
  }

  /** From the sign-in session cookie, else the actor's name; a preview session is per sign-in, never client-chosen. */
  private static String owner(HttpServletRequest http) {
    Object cookie = http.getAttribute(AccessFilter.SESSION_ID_ATTRIBUTE);
    return PreviewService.ownerKey(cookie instanceof String s ? "session:" + s : "actor:" + ActorContext.current().name());
  }

  private static byte[] toBytes(Object body) {
    try {
      return MAPPER.writeValueAsBytes(body);
    } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
      throw ApiException.badRequest("BAD_REQUEST", "The request body is not valid JSON.");
    }
  }

  private static UUID parse(String id) {
    try {
      return UUID.fromString(id);
    } catch (IllegalArgumentException e) {
      throw ApiException.badRequest("BAD_REQUEST", "Not a valid mock id.");
    }
  }
}
