package dev.mockrift.ai;

import java.time.OffsetDateTime;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** The single AI provider configuration row (ADR-0010). */
@Repository
public class AiSettingsRepository {

  public record Row(String baseUrl, String model, String apiKeyEnc, OffsetDateTime consentAt) {}

  private final JdbcTemplate jdbc;

  public AiSettingsRepository(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  public Optional<Row> find() {
    return jdbc.query("SELECT base_url, model, api_key_enc, consent_at FROM ai_settings WHERE id = 1",
        (rs, i) -> new Row(rs.getString(1), rs.getString(2), rs.getString(3),
            rs.getObject(4, OffsetDateTime.class))).stream().findFirst();
  }

  public void upsert(Row row, OffsetDateTime now) {
    jdbc.update("INSERT INTO ai_settings (id, base_url, model, api_key_enc, consent_at, updated_at) "
        + "VALUES (1, ?, ?, ?, ?, ?) ON CONFLICT (id) DO UPDATE SET base_url = EXCLUDED.base_url, "
        + "model = EXCLUDED.model, api_key_enc = EXCLUDED.api_key_enc, consent_at = EXCLUDED.consent_at, "
        + "updated_at = EXCLUDED.updated_at",
        row.baseUrl(), row.model(), row.apiKeyEnc(), row.consentAt(), now);
  }

  public void delete() {
    jdbc.update("DELETE FROM ai_settings WHERE id = 1");
  }
}
