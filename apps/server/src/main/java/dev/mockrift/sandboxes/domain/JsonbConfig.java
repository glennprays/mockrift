package dev.mockrift.sandboxes.domain;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.postgresql.util.PGobject;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.convert.converter.Converter;
import org.springframework.data.jdbc.core.convert.JdbcCustomConversions;

/**
 * JSONB mapping for sandbox_revisions.definition plus the SHA-256 checksum
 * helper used by revision writes. LinkedHashMap keeps key order stable so
 * checksums are deterministic.
 */
@Configuration
public class JsonbConfig {

  private static final ObjectMapper MAPPER = new ObjectMapper();

  @Bean
  public JdbcCustomConversions jdbcCustomConversions() {
    return new JdbcCustomConversions(java.util.List.of(
        new MapToJsonb(),
        new JsonbToMap(),
        // PG TIMESTAMPTZ arrives as java.sql.Timestamp; convert for OffsetDateTime fields.
        new org.springframework.core.convert.converter.Converter<java.sql.Timestamp, java.time.OffsetDateTime>() {
          @Override
          public java.time.OffsetDateTime convert(java.sql.Timestamp source) {
            return source.toInstant().atOffset(java.time.ZoneOffset.UTC);
          }
        }));
  }

  /** Map&lt;String,Object&gt; -> PGobject(jsonb) for writes. */
  static final class MapToJsonb implements Converter<Map<String, Object>, PGobject> {
    @Override
    public PGobject convert(Map<String, Object> source) {
      if (source == null) {
        return null;
      }
      try {
        PGobject pg = new PGobject();
        pg.setType("jsonb");
        pg.setValue(MAPPER.writeValueAsString(source));
        return pg;
      } catch (java.sql.SQLException | com.fasterxml.jackson.core.JsonProcessingException e) {
        throw new IllegalStateException("failed to serialize definition to JSONB", e);
      }
    }
  }

  /** PGobject(jsonb) -> LinkedHashMap for reads. */
  static final class JsonbToMap implements Converter<PGobject, LinkedHashMap> {
    @Override
    public LinkedHashMap convert(PGobject source) {
      if (source == null) {
        return null;
      }
      try {
        return MAPPER.readValue(source.getValue(), new TypeReference<LinkedHashMap<String, Object>>() {});
      } catch (Exception e) {
        throw new IllegalStateException("failed to deserialize definition from JSONB", e);
      }
    }
  }

  /** SHA-256 hex of the canonicalized (Jackson default, ordered map) definition. */
  public static String checksum(Map<String, Object> definition) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      byte[] hash = digest.digest(MAPPER.writeValueAsBytes(definition));
      StringBuilder sb = new StringBuilder(hash.length * 2);
      for (byte b : hash) {
        sb.append(Character.forDigit((b >> 4) & 0xF, 16));
        sb.append(Character.forDigit(b & 0xF, 16));
      }
      return sb.toString();
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 unavailable", e);
    } catch (Exception e) {
      throw new IllegalStateException("failed to canonicalize definition for checksum", e);
    }
  }
}
