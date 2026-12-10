package dev.mockrift.activity;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.mockrift.shared.security.Actor;
import dev.mockrift.shared.security.ActorContext;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Append-only audit trail written by the service layer, so the UI, API tokens and the agent leave the
 * same trail. Joins the caller's transaction when one is open. Details are redacted: keys that look like
 * credentials are dropped, long values are cut.
 */
@Service
public class ActivityService {

  public record Entry(long id, String occurredAt, String actorKind, String actorName, String approvedBy,
      String action, UUID mockId, String mockSlug, Map<String, Object> details) {}

  private static final int MAX_VALUE_CHARS = 500;
  private static final int MAX_DETAIL_BYTES = 4096;
  private static final List<String> SECRET_KEY_PARTS =
      List.of("password", "secret", "token", "apikey", "api_key", "authorization", "cookie", "signature");
  private static final ObjectMapper MAPPER = new ObjectMapper();

  private final JdbcTemplate jdbc;
  private final Clock clock;

  public ActivityService(JdbcTemplate jdbc, Clock clock) {
    this.jdbc = jdbc;
    this.clock = clock;
  }

  /** Records an action by the current actor (see {@link ActorContext}). */
  public void record(String action, UUID mockId, Map<String, ?> details) {
    record(ActorContext.current(), ActorContext.approvedBy(), action, mockId, details);
  }

  public void record(Actor actor, String approvedBy, String action, UUID mockId, Map<String, ?> details) {
    jdbc.update("INSERT INTO activity (occurred_at, actor_kind, actor_name, approved_by, action, sandbox_id, details) "
            + "VALUES (?, ?, ?, ?, ?, ?, ?::jsonb)",
        OffsetDateTime.now(clock), actor.kind().wire(), truncate(actor.name(), 64), approvedBy, action, mockId,
        serialize(details));
  }

  /** Newest first; {@code before} is the id of the last entry of the previous page. */
  public List<Entry> list(UUID mockId, Long before, int limit) {
    return jdbc.query("SELECT a.id, a.occurred_at, a.actor_kind, a.actor_name, a.approved_by, a.action, "
            + "a.sandbox_id, COALESCE(m.slug, s.slug), a.details::text FROM activity a LEFT JOIN mocks m ON m.id = a.sandbox_id "
            + "LEFT JOIN sandboxes s ON s.id = a.sandbox_id "
            + "WHERE (?::uuid IS NULL OR a.sandbox_id = ?::uuid) AND (?::bigint IS NULL OR a.id < ?::bigint) "
            + "ORDER BY a.id DESC LIMIT ?",
        (rs, i) -> new Entry(rs.getLong(1), rs.getObject(2, OffsetDateTime.class).toString(), rs.getString(3),
            rs.getString(4), rs.getString(5), rs.getString(6), rs.getObject(7, UUID.class), rs.getString(8),
            parse(rs.getString(9))),
        mockId, mockId, before, before, limit);
  }

  static Map<String, Object> redact(Map<String, ?> details) {
    Map<String, Object> out = new LinkedHashMap<>();
    if (details == null) {
      return out;
    }
    details.forEach((key, value) -> {
      String lower = key.toLowerCase(Locale.ROOT);
      if (SECRET_KEY_PARTS.stream().anyMatch(lower::contains)) {
        return;
      }
      out.put(key, value instanceof String s ? truncate(s, MAX_VALUE_CHARS)
          : value instanceof Number || value instanceof Boolean || value == null ? value
          : truncate(String.valueOf(value), MAX_VALUE_CHARS));
    });
    return out;
  }

  private static String serialize(Map<String, ?> details) {
    try {
      String json = MAPPER.writeValueAsString(redact(details));
      return json.length() > MAX_DETAIL_BYTES ? "{\"truncated\":true}" : json;
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("cannot serialize activity details", e);
    }
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> parse(String json) {
    try {
      return MAPPER.readValue(json, Map.class);
    } catch (JsonProcessingException e) {
      return Map.of();
    }
  }

  private static String truncate(String value, int max) {
    return value.length() <= max ? value : value.substring(0, max);
  }
}
