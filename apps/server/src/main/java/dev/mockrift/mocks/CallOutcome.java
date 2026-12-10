package dev.mockrift.mocks;

import java.util.List;
import java.util.Map;

/**
 * What to send back. {@code fault} is a network-level behaviour (reset or empty response) that replaces the HTTP
 * answer; {@code delayMs} is applied by the listener before answering and only reported by Send.
 */
public record CallOutcome(int status, Map<String, String> headers, byte[] body, int delayMs, Fault fault,
    boolean matched, String endpointId, String responseId, List<String> scenarios, Map<String, Object> explanation,
    String sessionKey, String callId) {

  public enum Fault { NONE, CONNECTION_RESET, EMPTY_RESPONSE }

  public String bodyText() {
    return body == null ? "" : new String(body, java.nio.charset.StandardCharsets.UTF_8);
  }
}
