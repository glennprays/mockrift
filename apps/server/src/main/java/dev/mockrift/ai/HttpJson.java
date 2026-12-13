package dev.mockrift.ai;

import com.fasterxml.jackson.core.JacksonException;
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
 * size cap, a timeout, and failures mapped to the typed provider errors. Messages are fixed sentences: a provider's
 * body, headers or the key never reach an error, a log or the client.
 */
final class HttpJson {

  static final ObjectMapper MAPPER = new ObjectMapper();
  static final int MAX_RESPONSE_BYTES = 4 * 1024 * 1024;

  static final String AUTH = "AI_PROVIDER_AUTH";
  static final String RATE_LIMITED = "AI_PROVIDER_RATE_LIMITED";
  static final String TIMEOUT = "AI_PROVIDER_TIMEOUT";
  static final String UNREACHABLE = "AI_PROVIDER_UNREACHABLE";
  static final String ERROR = "AI_PROVIDER_ERROR";

  private HttpJson() {}

  static AiProviderException mapStatus(int status) {
    if (status == 401 || status == 403) {
      return new AiProviderException(AUTH, "The provider rejected the API key. Check the key in Settings.");
    }
    if (status == 429) {
      return new AiProviderException(RATE_LIMITED, "The provider is limiting requests. Wait a moment and try again.");
    }
    if (status == 408 || status == 504) {
      return new AiProviderException(TIMEOUT, "The provider did not answer in time. Try again.");
    }
    if (status >= 300 && status < 400) {
      return new AiProviderException(ERROR, "The provider answered with a redirect, which Mockrift does not follow. Check its address.");
    }
    if (status == 502 || status == 503) {
      // Gateways answer 502/503 when the model behind them is overloaded or rate-limited upstream.
      return new AiProviderException(ERROR, "The provider is unavailable or overloaded right now (HTTP " + status + "). Wait a moment and try again.");
    }
    return new AiProviderException(ERROR, "The provider answered with an error (HTTP " + status + ").");
  }

  /** A provider answered 2xx with something the adapter cannot use. */
  static AiProviderException unusable(String sentence) {
    return new AiProviderException(ERROR, sentence);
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
    HttpResponse<InputStream> response;
    try {
      response = http.send(builder.timeout(timeout).header("Accept", "application/json").build(),
          HttpResponse.BodyHandlers.ofInputStream());
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new AiProviderException(ERROR, "The request to the provider was interrupted.");
    } catch (HttpTimeoutException e) {
      throw new AiProviderException(TIMEOUT, "The provider did not answer in time. Try again.");
    } catch (IOException e) {
      throw new AiProviderException(UNREACHABLE, "The provider could not be reached. Check its address and your network.");
    }
    byte[] body;
    try (InputStream in = response.body()) {
      int status = response.statusCode();
      if (status < 200 || status >= 300) {
        throw mapStatus(status);
      }
      body = in.readNBytes(MAX_RESPONSE_BYTES + 1);
    } catch (HttpTimeoutException e) {
      throw new AiProviderException(TIMEOUT, "The provider did not answer in time. Try again.");
    } catch (IOException e) {
      throw unusable("The provider's answer was cut off. Try again.");
    }
    if (body.length > MAX_RESPONSE_BYTES) {
      throw unusable("The provider's answer was too large.");
    }
    JsonNode out;
    try {
      out = MAPPER.readTree(body);
    } catch (JacksonException e) {
      throw unusable("The provider's answer was not valid JSON.");
    } catch (IOException e) {
      throw unusable("The provider's answer could not be read.");
    }
    if (out == null || !out.isObject()) {
      throw unusable("The provider's answer was not a JSON object.");
    }
    return out;
  }
}
