package dev.mockrift.mocks;

import com.fasterxml.jackson.databind.JsonNode;
import dev.mockrift.activity.ActivityService;
import dev.mockrift.shared.api.ApiException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** Per-mock settings that are not part of the definition: the optional access key, shown once and stored as a hash. */
@Service
public class MockSettings {

  public record Overview(UUID id, String slug, String name, int revision, String savedBy, String savedAt, boolean requireAccessKey,
      List<Receivers.Row> receivers) {}

  private final JdbcTemplate jdbc;
  private final TransactionTemplate tx;
  private final ActivityService activity;
  private final MockService mocks;
  private final MockSnapshots snapshots;
  private final Receivers receivers;
  private final SecureRandom random = new SecureRandom();

  public MockSettings(JdbcTemplate jdbc, TransactionTemplate tx, ActivityService activity, MockService mocks, MockSnapshots snapshots, Receivers receivers) {
    this.jdbc = jdbc;
    this.tx = tx;
    this.activity = activity;
    this.mocks = mocks;
    this.snapshots = snapshots;
    this.receivers = receivers;
  }

  public Overview overview(UUID mockId) {
    MockService.Summary s = mocks.summary(mockId);
    JsonNode current = mocks.view(mockId).path("mock").path("receivers");
    String at = jdbc.query("SELECT at FROM mock_revisions WHERE mock_id = ? AND number = ?", (rs, i) -> rs.getObject(1, java.time.OffsetDateTime.class).toString(),
        mockId, s.currentRevision()).stream().findFirst().orElse(s.updatedAt());
    return new Overview(s.id(), s.slug(), s.name(), s.currentRevision(), s.lastBy(), at, s.requireAccessKey(), receivers.rows(current));
  }

  /** Turns the access key requirement on and returns the new key once, or turns it off. A new key replaces the old. */
  public Map<String, Object> setAccessKey(UUID mockId, boolean require, boolean rotate) {
    snapshots.head(mockId).orElseThrow(() -> ApiException.notFound("No such mock."));
    String key = null;
    if (require && (rotate || jdbc.queryForObject("SELECT access_key_hash IS NULL FROM mocks WHERE id = ?", Boolean.class, mockId))) {
      byte[] bytes = new byte[24];
      random.nextBytes(bytes);
      key = "mrkey_" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
    final String newKey = key;
    tx.executeWithoutResult(s -> {
      if (!require) {
        jdbc.update("UPDATE mocks SET require_access_key = false, access_key_hash = NULL WHERE id = ?", mockId);
      } else if (newKey != null) {
        jdbc.update("UPDATE mocks SET require_access_key = true, access_key_hash = ? WHERE id = ?", CallService.hash(newKey), mockId);
      } else {
        jdbc.update("UPDATE mocks SET require_access_key = true WHERE id = ?", mockId);
      }
      activity.record(require ? "access_key.on" : "access_key.off", mockId, Map.of());
    });
    return newKey == null ? Map.of("requireAccessKey", require) : Map.of("requireAccessKey", true, "accessKey", newKey);
  }
}
