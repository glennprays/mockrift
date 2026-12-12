package dev.mockrift.mocks;

import com.fasterxml.jackson.databind.JsonNode;
import dev.mockrift.activity.ActivityService;
import dev.mockrift.shared.api.ApiException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** Sessions of a mock: list, read records, reset. Resetting `shared` needs explicit confirmation and is audited. */
@Service
public class MockSessions {

  public record SessionInfo(String key, int records, int pending, String lastUsedAt) {}

  private final JdbcTemplate jdbc;
  private final TransactionTemplate tx;
  private final ActivityService activity;
  private final MockSnapshots snapshots;
  private final RecordStore records;

  public MockSessions(JdbcTemplate jdbc, TransactionTemplate tx, ActivityService activity, MockSnapshots snapshots, RecordStore records) {
    this.jdbc = jdbc;
    this.tx = tx;
    this.activity = activity;
    this.snapshots = snapshots;
    this.records = records;
  }

  public List<SessionInfo> list(UUID mockId) {
    requireMock(mockId);
    List<SessionInfo> out = jdbc.query("SELECT s.session_key, s.last_used_at, "
            + "(SELECT count(*) FROM mock_records r WHERE r.mock_id = s.mock_id AND r.session_key = s.session_key), "
            + "(SELECT count(*) FROM mock_pending_changes p WHERE p.mock_id = s.mock_id AND p.session_key = s.session_key AND p.status = 'PENDING') "
            + "FROM mock_sessions s WHERE s.mock_id = ? ORDER BY (s.session_key = 'shared') DESC, s.last_used_at DESC",
        (rs, i) -> new SessionInfo(rs.getString(1), rs.getInt(3), rs.getInt(4), rs.getObject(2, OffsetDateTime.class).toString()), mockId);
    if (out.stream().noneMatch(s -> s.key().equals(SessionRegistry.SHARED))) {
      out = new ArrayList<>(out);
      out.add(0, new SessionInfo(SessionRegistry.SHARED, 0, 0, null));
    }
    return out;
  }

  /** Records of a resource in a session; seeds from initial data like a call would. */
  public List<Map<String, Object>> records(UUID mockId, String session, String resourceId) {
    CompiledMock mock = compiled(mockId);
    JsonNode resource = mock.resources().get(resourceId);
    if (resource == null) {
      throw ApiException.notFound("No such resource.");
    }
    if (!Evaluator.validSessionKey(session)) {
      throw ApiException.badRequest("BAD_REQUEST", "Not a valid session key.");
    }
    tx.executeWithoutResult(s -> {
      jdbc.update("INSERT INTO mock_sessions (mock_id, session_key, created_at, last_used_at) VALUES (?, ?, now(), now()) ON CONFLICT DO NOTHING", mockId, session);
      records.seed(mockId, session, resource);
    });
    List<Map<String, Object>> out = new ArrayList<>();
    records.list(mockId, session, resourceId, 1000).forEach(r -> out.add(asMap(r)));
    return out;
  }

  /** Clears the session's records, seeds, pending changes and idempotency keys; the next use seeds again. */
  public Map<String, Object> reset(UUID mockId, String session, boolean confirm) {
    requireMock(mockId);
    if (SessionRegistry.SHARED.equals(session) && !confirm) {
      int recordCount = jdbc.queryForObject("SELECT count(*) FROM mock_records WHERE mock_id = ? AND session_key = 'shared'", Integer.class, mockId);
      throw new ApiException(HttpStatus.CONFLICT, "CONFIRM_REQUIRED",
          "Resetting shared data removes " + recordCount + " record" + (recordCount == 1 ? "" : "s") + " and pending state changes. Sessions are not affected.",
          List.of(Map.of("session", "shared", "records", recordCount)));
    }
    return tx.execute(status -> {
      int removed = jdbc.update("DELETE FROM mock_records WHERE mock_id = ? AND session_key = ?", mockId, session);
      int pending = jdbc.update("DELETE FROM mock_pending_changes WHERE mock_id = ? AND session_key = ?", mockId, session);
      jdbc.update("DELETE FROM mock_session_seeds WHERE mock_id = ? AND session_key = ?", mockId, session);
      jdbc.update("DELETE FROM mock_idempotency WHERE mock_id = ? AND session_key = ?", mockId, session);
      jdbc.update("DELETE FROM mock_effect_counters WHERE mock_id = ? AND session_key = ?", mockId, session);
      activity.record("session.reset", mockId, Map.of("session", session, "records", removed, "pending", pending));
      Map<String, Object> out = new LinkedHashMap<>();
      out.put("session", session);
      out.put("records", removed);
      out.put("pending", pending);
      return out;
    });
  }

  private CompiledMock compiled(UUID mockId) {
    return snapshots.current(snapshots.head(mockId).orElseThrow(() -> ApiException.notFound("No such mock.")));
  }

  private void requireMock(UUID mockId) {
    snapshots.head(mockId).orElseThrow(() -> ApiException.notFound("No such mock."));
  }

  private static Map<String, Object> asMap(RecordStore.Rec r) {
    Map<String, Object> m = new LinkedHashMap<>();
    @SuppressWarnings("unchecked")
    Map<String, Object> view = (Map<String, Object>) MockService.plain(r.view());
    m.putAll(view);
    if (r.callbackUrl() != null) {
      m.put("callbackUrl", r.callbackUrl());
    }
    return m;
  }
}
