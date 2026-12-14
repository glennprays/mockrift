package dev.mockrift.shared.security;

import dev.mockrift.activity.ActivityService;
import dev.mockrift.shared.api.ApiException;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The one shared team password (Argon2id hash). Bootstrapped from MOCKRIFT_TEAM_PASSWORD only when no hash
 * is stored; afterwards the stored hash wins and the variable is ignored. The password is never generated,
 * logged or returned.
 */
@Service
public class TeamPasswordService implements SmartInitializingSingleton {

  private static final Logger log = LoggerFactory.getLogger(TeamPasswordService.class);

  public static final int MIN_LENGTH = 12;
  public static final int MAX_LENGTH = 128;

  private final JdbcTemplate jdbc;
  private final PasswordEncoder encoder;
  private final TransactionTemplate tx;
  private final ActivityService activity;
  private final Clock clock;
  private final String bootstrapPassword;

  public TeamPasswordService(JdbcTemplate jdbc, PasswordEncoder encoder, TransactionTemplate tx,
      ActivityService activity, Clock clock, @Value("${mockrift.security.team-password:}") String bootstrapPassword) {
    this.jdbc = jdbc;
    this.encoder = encoder;
    this.tx = tx;
    this.activity = activity;
    this.clock = clock;
    this.bootstrapPassword = bootstrapPassword;
  }

  /** Runs after all beans exist and before the web server starts accepting requests. */
  @Override
  public void afterSingletonsInstantiated() {
    if (bootstrapPassword == null || bootstrapPassword.isBlank()) {
      return;
    }
    if (configured()) {
      log.info("MOCKRIFT_TEAM_PASSWORD is set, but a team password is already stored; keeping the stored password. "
          + "Change it in Settings > Access.");
      return;
    }
    requirePolicy(bootstrapPassword, "MOCKRIFT_TEAM_PASSWORD");
    tx.executeWithoutResult(status -> {
      int inserted = jdbc.update("INSERT INTO team_credentials (id, password_hash, updated_at) VALUES (1, ?, ?) "
          + "ON CONFLICT (id) DO NOTHING", encoder.encode(bootstrapPassword), OffsetDateTime.now(clock));
      if (inserted == 1) {
        activity.record(Actor.SYSTEM, null, "team_password.bootstrap", null, Map.of());
      }
    });
  }

  public boolean configured() {
    return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM team_credentials)", Boolean.class));
  }

  public boolean matches(String password) {
    if (password == null || password.length() > MAX_LENGTH) {
      return false;
    }
    return jdbc.query("SELECT password_hash FROM team_credentials WHERE id = 1", (rs, i) -> rs.getString(1)).stream()
        .findFirst().map(hash -> encoder.matches(password, hash)).orElse(false);
  }

  /** Replaces the password and invalidates every session in one transaction. */
  public void change(String current, String replacement) {
    if (!matches(current)) {
      throw new ApiException(org.springframework.http.HttpStatus.FORBIDDEN, "PASSWORD_INCORRECT",
          "The current password is not correct.");
    }
    requirePolicy(replacement, "The new password");
    tx.executeWithoutResult(status -> {
      jdbc.update("UPDATE team_credentials SET password_hash = ?, updated_at = ? WHERE id = 1",
          encoder.encode(replacement), OffsetDateTime.now(clock));
      jdbc.update("DELETE FROM auth_sessions");
      activity.record("team_password.change", null, Map.of());
    });
  }

  static void requirePolicy(String password, String what) {
    if (password == null || password.length() < MIN_LENGTH || password.length() > MAX_LENGTH) {
      throw new IllegalArgumentException(what + " must be " + MIN_LENGTH + " to " + MAX_LENGTH + " characters.");
    }
  }
}
