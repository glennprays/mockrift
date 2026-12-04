package dev.mockrift.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.Map;

/**
 * Bounded JSON over HTTP for the vendor adapters: no redirects (a redirect could carry the key elsewhere), a response
 * size cap, a timeout, and status codes mapped to the typed provider errors. Never logs a body or a header.
 */
final class HttpJson {

  static final ObjectMapper MAPPER = new ObjectMapper();
  private static final int MAX_RESPONSE_BYTES = 4 * 1024 * 1024;

  private HttpJson() {}

  static AiProviderException mapStatus(int status) {
    if (status == 401 || status == 403) {
      return new AiProviderException("AI_PROVIDER_AUTH", "the provider rejected the API key (" + status + ")");
    }
    if (status == 429) {
      return new AiProviderException("AI_PROVIDER_RATE_LIMITED", "the provider rate-limited the request");
    }
    return new AiProviderException("AI_PROVIDER_ERROR", "provider answered " + status);
  }

  static JsonNode get(String url, Map<String, String> headers, Duration timeout) {
    return send(HttpRequest.newBuilder(URI.create(url)).GET(), headers, timeout);
  }

  static JsonNode post(String url, Map<String, String> headers, JsonNode body, Duration timeout) {
    return send(HttpRequest.newBuilder(URI.create(url)).header("Content-Type", "application/json")
        .POST(HttpRequest.BodyPublishers.ofString(body.toString())), headers, timeout);
  }

  private static JsonNode send(HttpRequest.Builder builder, Map<String, String> headers, Duration timeout) {
    headers.forEach(builder::header);
    HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).connectTimeout(timeout).build();
    try {
      HttpResponse<InputStream> response = http.send(builder.timeout(timeout).header("Accept", "application/json").build(),
          HttpResponse.BodyHandlers.ofInputStream());
      try (InputStream in = response.body()) {
        int status = response.statusCode();
        if (status < 200 || status >= 300) {
          throw mapStatus(status);
        }
        byte[] body = in.readNBytes(MAX_RESPONSE_BYTES + 1);
        if (body.length > MAX_RESPONSE_BYTES) {
          throw new AiProviderException("AI_PROVIDER_ERROR", "the provider's answer was too large");
        }
        return MAPPER.readTree(body);
      }
    } catch (AiProviderException e) {
      throw e;
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new AiProviderException("AI_PROVIDER_ERROR", "interrupted while contacting the provider");
    } catch (HttpTimeoutException e) {
      throw new AiProviderException("AI_PROVIDER_TIMEOUT", "the provider did not answer in time");
    } catch (IOException e) {
      throw new AiProviderException("AI_PROVIDER_UNREACHABLE", "the provider could not be reached");
    }
  }
}
