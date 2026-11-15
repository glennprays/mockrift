package dev.mockrift.simulation.service;

import dev.mockrift.sandboxes.domain.Sandbox;
import dev.mockrift.sandboxes.domain.SandboxRepository;
import dev.mockrift.shared.api.ApiException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Management-plane passthrough to the mock listener (D-009 posture: the target
 * host is always the local listener built from config — never client-supplied).
 * The UI calls this instead of 8081 directly, avoiding CORS on the listener.
 */
@Service
public class PlaygroundService {

  public record PlaygroundRequest(String method, String path, Map<String, String> headers, String body) {}

  public record PlaygroundResponse(int status, Map<String, String> headers, String bodySnippet, long latencyMs) {}

  private static final int MAX_SNIPPET = 16 * 1024;

  private final SandboxRepository sandboxes;
  private final HttpClient http;
  private final int listenerPort;

  public PlaygroundService(SandboxRepository sandboxes,
      @Value("${mockrift.mock-listener.port:8081}") int listenerPort) {
    this.sandboxes = sandboxes;
    this.listenerPort = listenerPort;
    this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
  }

  public PlaygroundResponse execute(UUID sandboxId, PlaygroundRequest request) {
    Sandbox sandbox = sandboxes.findById(sandboxId)
        .orElseThrow(() -> ApiException.notFound("sandbox " + sandboxId + " not found"));
    String path = request.path() == null ? "/" : request.path();
    if (!path.startsWith("/")) {
      throw ApiException.badRequest("BAD_REQUEST", "path must start with '/'");
    }
    String method = (request.method() == null ? "GET" : request.method()).toUpperCase();

    // Host is config-derived only; path is appended verbatim (D-009).
    URI uri = URI.create("http://127.0.0.1:" + listenerPort + "/s/" + sandbox.getSlug() + path);

    HttpRequest.Builder builder = HttpRequest.newBuilder(uri)
        .method(method, request.body() == null
            ? HttpRequest.BodyPublishers.noBody()
            : HttpRequest.BodyPublishers.ofString(request.body()));
    if (request.headers() != null) {
      request.headers().forEach((k, v) -> {
        if (!"host".equalsIgnoreCase(k) && !"content-length".equalsIgnoreCase(k)) {
          builder.header(k, v);
        }
      });
    }

    long start = System.nanoTime();
    HttpResponse<byte[]> response;
    try {
      response = http.send(builder.build(), HttpResponse.BodyHandlers.ofByteArray());
    } catch (Exception e) {
      throw new ApiException(org.springframework.http.HttpStatus.BAD_GATEWAY, "LISTENER_UNREACHABLE",
          "mock listener did not answer: " + e.getMessage());
    }
    long latencyMs = (System.nanoTime() - start) / 1_000_000;

    Map<String, String> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    response.headers().map().forEach((k, vs) -> headers.put(k, String.join(", ", vs)));

    byte[] raw = response.body();
    String snippet = raw == null ? "" : snippet(new String(raw, java.nio.charset.StandardCharsets.UTF_8));
    return new PlaygroundResponse(response.statusCode(), headers, snippet, latencyMs);
  }

  static String snippet(String body) {
    if (body.length() <= MAX_SNIPPET) {
      return body;
    }
    return body.substring(0, MAX_SNIPPET) + "…[truncated]";
  }
}
