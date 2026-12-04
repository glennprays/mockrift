package dev.mockrift.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.openai.errors.OpenAIIoException;
import com.openai.errors.OpenAIServiceException;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Talks to one OpenAI-compatible endpoint (ADR-0010). Messages never contain the key, prompt or response body. */
@Component
public class AiProviderClient {

  private static final Logger LOG = LoggerFactory.getLogger(AiProviderClient.class);
  private static final ObjectMapper MAPPER = new ObjectMapper();
  private static final int MAX_MODELS_BYTES = 2 * 1024 * 1024;
  private static final int MAX_MODELS = 1000;

  private final Duration timeout;
  private final Duration modelsTimeout;

  public AiProviderClient(@Value("${mockrift.ai.timeout:120s}") Duration timeout,
      @Value("${mockrift.ai.models-timeout:15s}") Duration modelsTimeout) {
    this.timeout = timeout;
    this.modelsTimeout = modelsTimeout;
  }

  public String chat(AiSettingsService.Connection c, String system, String user) {
    long started = System.nanoTime();
    String outcome = "OK";
    try {
      OpenAiChatOptions.Builder b = OpenAiChatOptions.builder();
      b.baseUrl(c.baseUrl());
      b.apiKey(c.apiKey());
      b.model(c.model());
      b.temperature(0.2);
      b.timeout(timeout);
      b.maxRetries(0);
      OpenAiChatModel model = OpenAiChatModel.builder().options(b.build()).build();
      String text = model.call(new Prompt(List.of(new SystemMessage(system), new UserMessage(user))))
          .getResult().getOutput().getText();
      if (text == null || text.isBlank()) {
        throw new AiProviderException("AI_OUTPUT_INVALID", "the model returned an empty reply");
      }
      return text;
    } catch (AiProviderException e) {
      outcome = e.code();
      throw e;
    } catch (RuntimeException e) {
      AiProviderException mapped = map(e);
      outcome = mapped.code();
      throw mapped;
    } finally {
      LOG.info("ai chat model={} durationMs={} outcome={}", c.model(), (System.nanoTime() - started) / 1_000_000,
          outcome);
    }
  }

  public List<String> listModels(String baseUrl, String apiKey) {
    HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER)
        .connectTimeout(modelsTimeout).build();
    HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/models"))
        .timeout(modelsTimeout).header("Authorization", "Bearer " + apiKey).header("Accept", "application/json")
        .GET().build();
    try {
      HttpResponse<InputStream> response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
      try (InputStream in = response.body()) {
        int status = response.statusCode();
        if (status != 200) {
          throw mapStatus(status);
        }
        byte[] body = in.readNBytes(MAX_MODELS_BYTES);
        JsonNode data = MAPPER.readTree(body).path("data");
        if (!data.isArray()) {
          throw new AiProviderException("AI_PROVIDER_ERROR", "the provider's model list has no data array");
        }
        List<String> ids = new ArrayList<>();
        for (JsonNode item : data) {
          JsonNode id = item.get("id");
          if (id != null && id.isTextual()) {
            ids.add(id.asText());
          }
        }
        ids.sort(String::compareTo);
        return ids.size() > MAX_MODELS ? new ArrayList<>(ids.subList(0, MAX_MODELS)) : ids;
      }
    } catch (AiProviderException e) {
      throw e;
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new AiProviderException("AI_PROVIDER_ERROR", "interrupted while contacting the provider");
    } catch (IOException e) {
      throw map(e);
    }
  }

  static AiProviderException mapStatus(int status) {
    if (status == 401 || status == 403) {
      return new AiProviderException("AI_PROVIDER_AUTH", "the provider rejected the API key (" + status + ")");
    }
    if (status == 429) {
      return new AiProviderException("AI_PROVIDER_RATE_LIMITED", "the provider rate-limited the request");
    }
    return new AiProviderException("AI_PROVIDER_ERROR", "provider answered " + status);
  }

  static AiProviderException map(Throwable e) {
    boolean timedOut = false;
    boolean io = false;
    for (Throwable t = e; t != null; t = t.getCause()) {
      if (t instanceof OpenAIServiceException s) {
        return mapStatus(s.statusCode());
      }
      if (t instanceof HttpTimeoutException || t instanceof java.io.InterruptedIOException
          || t instanceof java.util.concurrent.TimeoutException) {
        timedOut = true;
      }
      if (t instanceof OpenAIIoException || t instanceof IOException) {
        io = true;
      }
    }
    if (timedOut) {
      return new AiProviderException("AI_PROVIDER_TIMEOUT", "the provider did not answer in time");
    }
    if (io) {
      return new AiProviderException("AI_PROVIDER_UNREACHABLE", "the provider could not be reached");
    }
    return new AiProviderException("AI_PROVIDER_ERROR", "the provider call failed");
  }
}
