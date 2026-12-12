package dev.mockrift.mocks;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Records per mock, session and resource, seeded lazily from the resource's initial data. */
@Repository
public class RecordStore {

  public record Rec(String id, JsonNode data, String state, String callbackUrl, OffsetDateTime createdAt, OffsetDateTime updatedAt) {
    /** Fields as a template or response sees them: the data plus id, state and times. */
    public ObjectNode view() {
      ObjectNode o = data.isObject() ? ((ObjectNode) data).deepCopy() : new ObjectMapper().createObjectNode();
      o.put("id", id);
      if (state != null) {
        o.put("state", state);
      }
      o.put("createdAt", createdAt.toString());
      o.put("updatedAt", updatedAt.toString());
      return o;
    }
  }

  private static final ObjectMapper MAPPER = new ObjectMapper();
  private static final String COLS = "record_id, data::text, state, callback_url, created_at, updated_at";

  private final JdbcTemplate jdbc;
  private final Clock clock;

  public RecordStore(JdbcTemplate jdbc, Clock clock) {
    this.jdbc = jdbc;
    this.clock = clock;
  }

  /** Copies the resource's initial records into the session once; safe under concurrent first use. */
  public void seed(UUID mockId, String session, JsonNode resource) {
    String resourceId = resource.path("id").asText();
    int claimed = jdbc.update("INSERT INTO mock_session_seeds (mock_id, session_key, resource_id) VALUES (?, ?, ?::uuid) "
        + "ON CONFLICT DO NOTHING", mockId, session, resourceId);
    if (claimed == 0) {
      return;
    }
    OffsetDateTime now = OffsetDateTime.now(clock);
    String initial = resource.hasNonNull("initialState") ? resource.get("initialState").asText() : null;
    for (JsonNode r : resource.path("initialRecords")) {
      ObjectNode data = ((ObjectNode) r).deepCopy();
      String id = data.remove("id").asText();
      String state = data.has("state") ? data.remove("state").asText() : initial;
      jdbc.update("INSERT INTO mock_records (mock_id, session_key, resource_id, record_id, data, state, seeded, created_at, updated_at) "
          + "VALUES (?, ?, ?::uuid, ?, ?::jsonb, ?, true, ?, ?) ON CONFLICT DO NOTHING",
          mockId, session, resourceId, id, data.toString(), state, now, now);
    }
  }

  public List<Rec> list(UUID mockId, String session, String resourceId, int limit) {
    return jdbc.query("SELECT " + COLS + " FROM mock_records WHERE mock_id = ? AND session_key = ? AND resource_id = ?::uuid "
        + "ORDER BY created_at DESC, record_id LIMIT ?", (rs, i) -> map(rs), mockId, session, resourceId, limit);
  }

  public Optional<Rec> find(UUID mockId, String session, String resourceId, String id, boolean lock) {
    return jdbc.query("SELECT " + COLS + " FROM mock_records WHERE mock_id = ? AND session_key = ? AND resource_id = ?::uuid "
        + "AND record_id = ?" + (lock ? " FOR UPDATE" : ""), (rs, i) -> map(rs), mockId, session, resourceId, id)
        .stream().findFirst();
  }

  public int count(UUID mockId, String session, String resourceId) {
    Integer n = jdbc.queryForObject("SELECT count(*) FROM mock_records WHERE mock_id = ? AND session_key = ? AND resource_id = ?::uuid",
        Integer.class, mockId, session, resourceId);
    return n == null ? 0 : n;
  }

  public Rec insert(UUID mockId, String session, String resourceId, String id, JsonNode data, String state, String callbackUrl) {
    OffsetDateTime now = OffsetDateTime.now(clock);
    jdbc.update("INSERT INTO mock_records (mock_id, session_key, resource_id, record_id, data, state, callback_url, created_at, updated_at) "
        + "VALUES (?, ?, ?::uuid, ?, ?::jsonb, ?, ?, ?, ?)", mockId, session, resourceId, id, data.toString(), state, callbackUrl, now, now);
    return new Rec(id, data, state, callbackUrl, now, now);
  }

  public void updateData(UUID mockId, String session, String resourceId, String id, JsonNode data) {
    jdbc.update("UPDATE mock_records SET data = ?::jsonb, updated_at = ? WHERE mock_id = ? AND session_key = ? AND resource_id = ?::uuid AND record_id = ?",
        data.toString(), OffsetDateTime.now(clock), mockId, session, resourceId, id);
  }

  public void updateState(UUID mockId, String session, String resourceId, String id, String state) {
    jdbc.update("UPDATE mock_records SET state = ?, updated_at = ? WHERE mock_id = ? AND session_key = ? AND resource_id = ?::uuid AND record_id = ?",
        state, OffsetDateTime.now(clock), mockId, session, resourceId, id);
  }

  public void delete(UUID mockId, String session, String resourceId, String id) {
    jdbc.update("DELETE FROM mock_pending_changes WHERE mock_id = ? AND session_key = ? AND resource_id = ?::uuid AND record_id = ?",
        mockId, session, resourceId, id);
    jdbc.update("DELETE FROM mock_records WHERE mock_id = ? AND session_key = ? AND resource_id = ?::uuid AND record_id = ?",
        mockId, session, resourceId, id);
  }

  private static Rec map(java.sql.ResultSet rs) throws java.sql.SQLException {
    try {
      return new Rec(rs.getString(1), MAPPER.readTree(rs.getString(2)), rs.getString(3), rs.getString(4),
          rs.getObject(5, OffsetDateTime.class), rs.getObject(6, OffsetDateTime.class));
    } catch (java.io.IOException e) {
      throw new java.sql.SQLException(e);
    }
  }
}
