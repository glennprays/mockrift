package dev.mockrift.shared.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Server-side browser sessions in PostgreSQL. The browser holds an opaque random id; only its SHA-256 is
 * stored. Sessions expire after an idle period and an absolute lifetime, and die all at once when the
 * password changes.
 */
@Service
public class SessionService {

  public record Session(String displayName, String csrfToken) {}

  public record Issued(String sessionId, Session session, Duration maxAge) {}

  private static final Duration TOUCH_INTERVAL = Duration.ofMinutes(1);

  private final JdbcTemplate jdbc;
  private final Clock clock;
  private final Duration idle;
  private final Duration absolute;
  private final SecureRandom random = new SecureRandom();

  public SessionService(JdbcTemplate jdbc, Clock clock,
      @Value("${mockrift.security.session.idle:12h}") Duration idle,
      @Value("${mockrift.security.session.absolute:7d}") Duration absolute) {
    this.jdbc = jdbc;
    this.clock = clock;
    this.idle = idle;
    this.absolute = absolute;
  }

  public Issued create(String displayName) {
    OffsetDateTime now = OffsetDateTime.now(clock);
    jdbc.update("DELETE FROM auth_sessions WHERE expires_at <= ? OR last_seen_at <= ?", now, now.minus(idle));
    String id = token();
    String csrf = token();
    jdbc.update("INSERT INTO auth_sessions (id_hash, csrf_token, display_name, created_at, last_seen_at, expires_at) "
        + "VALUES (?, ?, ?, ?, ?, ?)", hash(id), csrf, displayName, now, now, now.plus(absolute));
    return new Issued(id, new Session(displayName, csrf), absolute);
  }

  /** The live session for a cookie value, refreshing its last-seen time at most once a minute. */
  public Optional<Session> find(String sessionId) {
    if (sessionId == null || sessionId.isEmpty() || sessionId.length() > 128) {
      return Optional.empty();
    }
    OffsetDateTime now = OffsetDateTime.now(clock);
    String hash = hash(sessionId);
    Optional<Object[]> row = jdbc.query("SELECT display_name, csrf_token, last_seen_at FROM auth_sessions "
            + "WHERE id_hash = ? AND expires_at > ? AND last_seen_at > ?",
        (rs, i) -> new Object[] {rs.getString(1), rs.getString(2), rs.getObject(3, OffsetDateTime.class)},
        hash, now, now.minus(idle)).stream().findFirst();
    row.ifPresent(r -> {
      if (((OffsetDateTime) r[2]).isBefore(now.minus(TOUCH_INTERVAL))) {
        jdbc.update("UPDATE auth_sessions SET last_seen_at = ? WHERE id_hash = ?", now, hash);
      }
    });
    return row.map(r -> new Session((String) r[0], (String) r[1]));
  }

  public void invalidate(String sessionId) {
    jdbc.update("DELETE FROM auth_sessions WHERE id_hash = ?", hash(sessionId));
  }

  public int invalidateAll() {
    return jdbc.update("DELETE FROM auth_sessions");
  }

  private String token() {
    byte[] bytes = new byte[32];
    random.nextBytes(bytes);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
  }

  static String hash(String value) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }
}
