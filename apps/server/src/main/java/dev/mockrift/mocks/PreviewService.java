package dev.mockrift.mocks;

import com.fasterxml.jackson.databind.JsonNode;
import dev.mockrift.shared.api.ApiException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Send: evaluates an unsaved endpoint in-process against the caller's own preview session. No internal header can
 * select a session or skip access: the session key is derived on the server from the authenticated caller, and
 * the unsaved endpoint replaces the saved one only inside this call's private copy of the snapshot.
 */
@Service
public class PreviewService {

  public record Result(CallOutcome outcome, String sessionKey, int revision, int elapsedMs) {}

  private final MockService mocks;
  private final MockSnapshots snapshots;
  private final Evaluator evaluator;
  private final CallLog callLog;
  private final SessionRegistry sessions;

  public PreviewService(MockService mocks, MockSnapshots snapshots, Evaluator evaluator, CallLog callLog, SessionRegistry sessions) {
    this.sessions = sessions;
    this.mocks = mocks;
    this.snapshots = snapshots;
    this.evaluator = evaluator;
    this.callLog = callLog;
  }

  /** {@code owner} is a server-derived caller key (hash of the sign-in session or token name), never client input. */
  public Result preview(UUID mockId, JsonNode endpoint, String existingEndpointId, CallRequest request, String owner) {
    ItemValidator.Result checked = mocks.validateDraftEndpoint(mockId, endpoint, existingEndpointId);
    if (!checked.errors().isEmpty()) {
      throw MockService.validation(checked.errors());
    }
    CompiledMock base;
    int revision = 0;
    if (mockId == null) {
      base = CompiledMock.empty();
    } else {
      var head = snapshots.head(mockId).orElseThrow(() -> ApiException.notFound("No such mock."));
      base = snapshots.current(head);
      revision = base.revision();
    }
    CompiledMock withDraft;
    try {
      withDraft = base.withEndpoint(checked.item());
    } catch (CompiledMock.CompileException e) {
      throw MockService.validation(new FieldError("path", e.getMessage() + "."));
    }
    String sessionKey = "preview-" + owner;
    if (mockId != null) {
      sessions.touch(mockId, sessionKey); // data endpoints store records per session, which needs the session row
    }
    long t0 = System.nanoTime();
    CallOutcome outcome = evaluator.evaluate(withDraft, request, sessionKey);
    int elapsed = (int) ((System.nanoTime() - t0) / 1_000_000) + outcome.delayMs();
    if (mockId != null) {
      callLog.record(mockId, sessionKey, request, outcome, elapsed, true, revision);
    }
    return new Result(outcome, sessionKey, revision, elapsed);
  }

  /**
   * Sends a call to the saved mock as a test, the way a caller would, in a named session, and logs it as a preview.
   * Used by the agent for approved test calls: the same evaluation and log as a real call, never an unsaved endpoint.
   */
  public Result sendSaved(UUID mockId, CompiledMock saved, CallRequest request, String sessionKey) {
    sessions.touch(mockId, sessionKey);
    long t0 = System.nanoTime();
    CallOutcome outcome = evaluator.evaluate(saved, request, sessionKey);
    int elapsed = (int) ((System.nanoTime() - t0) / 1_000_000) + outcome.delayMs();
    callLog.record(mockId, sessionKey, request, outcome, elapsed, true, saved.revision());
    return new Result(outcome, sessionKey, saved.revision(), elapsed);
  }

  /** A short stable key for a caller; the input is never stored or shown. */
  public static String ownerKey(String secretPart) {
    return CallService.hash(secretPart).substring(0, 12);
  }

  public static Map<String, Object> view(Result r) {
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("status", r.outcome().status());
    out.put("headers", r.outcome().headers());
    out.put("body", new String(r.outcome().body() == null ? new byte[0] : r.outcome().body(), StandardCharsets.UTF_8));
    out.put("timeMs", r.elapsedMs());
    out.put("delayMs", r.outcome().delayMs());
    out.put("matched", r.outcome().matched());
    out.put("responseId", r.outcome().responseId());
    out.put("scenarios", List.copyOf(r.outcome().scenarios()));
    out.put("sessionKey", r.sessionKey());
    out.put("revision", r.revision());
    if (r.outcome().explanation() != null) {
      out.put("explanation", r.outcome().explanation());
    }
    return out;
  }
}
