package dev.mockrift.mocks;

import com.fasterxml.jackson.databind.JsonNode;
import dev.mockrift.shared.api.ApiException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Entry point for a call to /s/{slug}/...: access, session, snapshot, evaluation and logging, in that order and with
 * no effect before the access key is accepted (BACKEND-FLOW 3). The listener filter and Send both come through here.
 */
@Service
public class CallService {

  private static final Logger log = LoggerFactory.getLogger(CallService.class);
  public static final String SESSION_HEADER = "mockrift-session";
  public static final String KEY_HEADER = "mockrift-key";
  public static final String KEY_QUERY = "mockrift_key";

  private final MockSnapshots snapshots;
  private final Evaluator evaluator;
  private final SessionRegistry sessions;
  private final CallLog callLog;

  public CallService(MockSnapshots snapshots, Evaluator evaluator, SessionRegistry sessions, CallLog callLog) {
    this.snapshots = snapshots;
    this.evaluator = evaluator;
    this.sessions = sessions;
    this.callLog = callLog;
  }

  /** The slug of a /s/{slug}/... URL, or empty. */
  public static Optional<String> slugOf(String url) {
    if (url == null || !url.startsWith("/s/")) {
      return Optional.empty();
    }
    String rest = url.substring(3);
    int end = rest.length();
    for (char c : new char[] {'/', '?'}) {
      int i = rest.indexOf(c);
      if (i >= 0) {
        end = Math.min(end, i);
      }
    }
    String slug = rest.substring(0, end);
    return slug.isEmpty() || slug.equals("__health") ? Optional.empty() : Optional.of(slug);
  }

  /** Whether a slug belongs to a v2 mock (the answer to the size check needs it before the body is read). */
  public Optional<Boolean> isV2Mock(String slug) {
    return Optional.of(snapshots.head(slug).isPresent());
  }

  /** Raw call as received by the listener. */
  public record Incoming(String method, String url, Map<String, List<String>> headers, byte[] body) {}

  /** Empty when the URL does not belong to a v2 mock (the legacy handlers keep it). */
  public Optional<CallOutcome> handle(Incoming in) {
    Optional<String> slug = slugOf(in.url());
    if (slug.isEmpty()) {
      return Optional.empty();
    }
    Optional<MockSnapshots.Head> head = snapshots.head(slug.get());
    if (head.isEmpty()) {
      return Optional.empty();
    }
    long started = System.nanoTime();
    Map<String, String> headers = lowerHeaders(in.headers());
    String rawUrl = in.url();
    int q = rawUrl.indexOf('?');
    String rawPath = q < 0 ? rawUrl : rawUrl.substring(0, q);
    String rawQuery = q < 0 ? "" : rawUrl.substring(q + 1);
    Map<String, String> query = parseQuery(rawQuery);

    String presentedKey = headers.get(KEY_HEADER) != null ? headers.get(KEY_HEADER) : query.get(KEY_QUERY);
    headers.remove(KEY_HEADER);
    query.remove(KEY_QUERY);
    if (head.get().requireAccessKey() && !keyAccepted(presentedKey, head.get().accessKeyHash())) {
      return Optional.of(plain(401, "access_key_required",
          "This mock needs its access key. Send it as the Mockrift-Key header."));
    }
    String sessionKey = headers.get(SESSION_HEADER) == null || headers.get(SESSION_HEADER).isBlank()
        ? SessionRegistry.SHARED : headers.get(SESSION_HEADER).trim();
    if (!Evaluator.validSessionKey(sessionKey)) {
      return Optional.of(plain(400, "invalid_session",
          "Mockrift-Session may use letters, digits, dots, dashes, colons and underscores (128 characters at most)."));
    }
    String path = rawPath.substring(3 + head.get().slug().length());
    if (path.isEmpty()) {
      path = "/";
    }
    CallRequest request = new CallRequest(in.method(), path, query, headers, in.body());
    CompiledMock mock;
    try {
      mock = snapshots.current(head.get());
    } catch (ApiException e) {
      return Optional.of(plain(503, "revision_unavailable", e.getMessage()));
    }
    try {
      sessions.touch(head.get().id(), sessionKey);
    } catch (ApiException e) {
      return Optional.of(plain(e.status().value(), "too_many_sessions", e.getMessage()));
    }
    CallOutcome outcome = evaluator.evaluate(mock, request, sessionKey);
    int elapsed = (int) ((System.nanoTime() - started) / 1_000_000) + outcome.delayMs();
    try {
      java.util.UUID id = callLog.record(head.get().id(), sessionKey, request, outcome, elapsed, false, mock.revision());
      outcome = withCallId(outcome, id.toString());
    } catch (RuntimeException e) {
      log.warn("call log write failed: {}", e.getMessage());
    }
    return Optional.of(outcome);
  }

  private static CallOutcome withCallId(CallOutcome o, String id) {
    return new CallOutcome(o.status(), o.headers(), o.body(), o.delayMs(), o.fault(), o.matched(), o.endpointId(),
        o.responseId(), o.scenarios(), o.explanation(), o.sessionKey(), id);
  }

  static boolean keyAccepted(String presented, String storedHash) {
    if (presented == null || storedHash == null) {
      return false;
    }
    return MessageDigest.isEqual(hash(presented).getBytes(StandardCharsets.UTF_8), storedHash.getBytes(StandardCharsets.UTF_8));
  }

  public static String hash(String key) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8)));
    } catch (java.security.NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  private static CallOutcome plain(int status, String code, String message) {
    Map<String, String> headers = new LinkedHashMap<>();
    headers.put("Content-Type", "application/json");
    String json = "{\"error\":\"" + code + "\",\"message\":\"" + message.replace("\"", "'") + "\"}";
    return new CallOutcome(status, headers, json.getBytes(StandardCharsets.UTF_8), 0, CallOutcome.Fault.NONE, false, null,
        null, List.of(), null, null, null);
  }

  static Map<String, String> lowerHeaders(Map<String, List<String>> in) {
    Map<String, String> out = new LinkedHashMap<>();
    in.forEach((k, v) -> {
      if (!v.isEmpty()) {
        out.putIfAbsent(k.toLowerCase(java.util.Locale.ROOT), v.get(0));
      }
    });
    return out;
  }

  static Map<String, String> parseQuery(String raw) {
    Map<String, String> out = new LinkedHashMap<>();
    if (raw == null || raw.isEmpty()) {
      return out;
    }
    for (String pair : raw.split("&")) {
      if (pair.isEmpty()) {
        continue;
      }
      int eq = pair.indexOf('=');
      String k = decode(eq < 0 ? pair : pair.substring(0, eq));
      String v = eq < 0 ? "" : decode(pair.substring(eq + 1));
      out.putIfAbsent(k, v);
      if (out.size() >= 100) {
        break;
      }
    }
    return out;
  }

  private static String decode(String s) {
    try {
      return java.net.URLDecoder.decode(s, StandardCharsets.UTF_8);
    } catch (IllegalArgumentException e) {
      return s;
    }
  }
}
