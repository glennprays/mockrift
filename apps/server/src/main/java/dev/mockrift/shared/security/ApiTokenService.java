package dev.mockrift.shared.security;

import dev.mockrift.activity.ActivityService;
import dev.mockrift.shared.api.ApiException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** Named management API tokens for CI: random, stored hashed, shown once, attributed by name in Activity. */
@Service
public class ApiTokenService {

  public record TokenView(UUID id, String name, String hint, String createdBy, String createdAt, String lastUsedAt,
      String revokedAt) {}

  public record Created(TokenView token, String secret) {}

  static final String PREFIX = "mrk_";
  private static final java.time.Duration TOUCH_INTERVAL = java.time.Duration.ofMinutes(1);

  private final JdbcTemplate jdbc;
  private final TransactionTemplate tx;
  private final ActivityService activity;
  private final Clock clock;
  private final SecureRandom random = new SecureRandom();

  public ApiTokenService(JdbcTemplate jdbc, TransactionTemplate tx, ActivityService activity, Clock clock) {
    this.jdbc = jdbc;
    this.tx = tx;
    this.activity = activity;
    this.clock = clock;
  }

  public Created create(String name) {
    String clean = name == null ? "" : name.trim();
    if (clean.isEmpty() || clean.length() > 64 || clean.chars().anyMatch(Character::isISOControl)) {
      throw ApiException.badRequest("BAD_REQUEST", "The token name must be 1 to 64 printable characters.");
    }
    byte[] raw = new byte[32];
    random.nextBytes(raw);
    String secret = PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
    UUID id = UUID.randomUUID();
    OffsetDateTime now = OffsetDateTime.now(clock);
    try {
      tx.executeWithoutResult(status -> {
        jdbc.update("INSERT INTO api_tokens (id, name, token_hash, token_hint, created_by, created_at) "
                + "VALUES (?, ?, ?, ?, ?, ?)", id, clean, SessionService.hash(secret),
            secret.substring(secret.length() - 4), ActorContext.current().name(), now);
        activity.record("token.create", null, Map.of("name", clean, "tokenId", id.toString()));
      });
    } catch (org.springframework.dao.DuplicateKeyException e) {
      throw ApiException.conflict("TOKEN_NAME_IN_USE", "A token named '" + clean + "' already exists. Pick another name or delete that one.");
    }
    return new Created(find(id), secret);
  }

  public List<TokenView> list() {
    return jdbc.query(SELECT + " ORDER BY created_at DESC, id", ApiTokenService::view);
  }

  public void revoke(UUID id) {
    tx.executeWithoutResult(status -> {
      TokenView token = find(id);
      if (token == null) {
        throw ApiException.notFound("token " + id + " not found");
      }
      if (token.revokedAt() == null) {
        jdbc.update("UPDATE api_tokens SET revoked_at = ? WHERE id = ? AND revoked_at IS NULL",
            OffsetDateTime.now(clock), id);
        activity.record("token.revoke", null, Map.of("name", token.name(), "tokenId", id.toString()));
      }
    });
  }

  /** The token's name when the presented bearer value is an active API token. */
  public Optional<String> authenticate(String presented) {
    if (presented == null || !presented.startsWith(PREFIX) || presented.length() > 128) {
      return Optional.empty();
    }
    String hash = SessionService.hash(presented);
    OffsetDateTime now = OffsetDateTime.now(clock);
    return jdbc.query("SELECT id, name, last_used_at FROM api_tokens WHERE token_hash = ? AND revoked_at IS NULL",
        (rs, i) -> new Object[] {rs.getObject(1, UUID.class), rs.getString(2), rs.getObject(3, OffsetDateTime.class)},
        hash).stream().findFirst().map(r -> {
          OffsetDateTime last = (OffsetDateTime) r[2];
          if (last == null || last.isBefore(now.minus(TOUCH_INTERVAL))) {
            jdbc.update("UPDATE api_tokens SET last_used_at = ? WHERE id = ?", now, r[0]);
          }
          return (String) r[1];
        });
  }

  private TokenView find(UUID id) {
    return jdbc.query(SELECT + " WHERE id = ?", ApiTokenService::view, id).stream().findFirst().orElse(null);
  }

  private static final String SELECT =
      "SELECT id, name, token_hint, created_by, created_at, last_used_at, revoked_at FROM api_tokens";

  private static TokenView view(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
    return new TokenView(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4),
        rs.getObject(5, OffsetDateTime.class).toString(), text(rs.getObject(6, OffsetDateTime.class)),
        text(rs.getObject(7, OffsetDateTime.class)));
  }

  private static String text(OffsetDateTime time) {
    return time == null ? null : time.toString();
  }
}
