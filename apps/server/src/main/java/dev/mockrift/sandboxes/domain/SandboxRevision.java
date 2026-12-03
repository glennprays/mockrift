package dev.mockrift.sandboxes.domain;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Transient;
import org.springframework.data.domain.Persistable;
import org.springframework.data.relational.core.mapping.Table;

/**
 * Revision aggregate. definition_jsonb is mapped through a String property
 * (serialized/deserialized in-process) because Spring Data JDBC treats
 * Map properties as aggregates, bypassing custom converters.
 */
@Table("sandbox_revisions")
public class SandboxRevision implements Persistable<UUID> {

  public static final ObjectMapper JSON = new ObjectMapper();
  private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

  public static final String STATUS_DRAFT = "DRAFT";
  public static final String STATUS_PUBLISHED = "PUBLISHED";

  @Id
  private UUID id;

  private UUID sandboxId;

  private Integer revision;

  /** JSONB column value as serialized JSON text. */
  private String definition;

  private String schemaVersion;

  private String status;

  private String checksum;

  private OffsetDateTime publishedAt;

  private OffsetDateTime createdAt;

  private OffsetDateTime updatedAt;

  @Transient
  private boolean isNew;

  public static SandboxRevision newDraft(UUID sandboxId, int nextRevision, Map<String, Object> definition, String checksum,
      OffsetDateTime now) {
    SandboxRevision r = new SandboxRevision();
    r.id = UUID.randomUUID();
    r.sandboxId = sandboxId;
    r.revision = nextRevision;
    r.definition = writeJson(definition);
    r.schemaVersion = declaredSchemaVersion(definition, "0.2");
    r.status = STATUS_DRAFT;
    r.checksum = checksum;
    r.createdAt = now;
    r.updatedAt = r.createdAt;
    r.isNew = true;
    return r;
  }

  public boolean isDraft() { return STATUS_DRAFT.equals(status); }

  public boolean isPublished() { return STATUS_PUBLISHED.equals(status); }

  public void publish(OffsetDateTime now) {
    this.status = STATUS_PUBLISHED;
    this.publishedAt = now;
    this.updatedAt = this.publishedAt;
  }

  public void applyDefinition(Map<String, Object> definition, String checksum, OffsetDateTime now) {
    this.definition = writeJson(definition);
    this.schemaVersion = declaredSchemaVersion(definition, this.schemaVersion);
    this.checksum = checksum;
    this.updatedAt = now;
  }

  /**
   * The definition's own schemaVersion string, or the fallback when absent or
   * not a string. Drafts are not validated on save, so values longer than the
   * 16-character column are ignored rather than failing the write.
   */
  private static String declaredSchemaVersion(Map<String, Object> definition, String fallback) {
    Object declared = definition.get("schemaVersion");
    return declared instanceof String s && s.length() <= 16 ? s : fallback;
  }

  /** Deserialized view of the stored definition JSON. */
  public Map<String, Object> definitionAsMap() {
    return readJson(definition);
  }

  /** Tree view for the serving translator. */
  public com.fasterxml.jackson.databind.JsonNode definitionAsJson() {
    return JSON.valueToTree(definitionAsMap());
  }

  public static String writeJson(Map<String, Object> definition) {
    try {
      return JSON.writeValueAsString(definition);
    } catch (Exception e) {
      throw new IllegalStateException("failed to serialize definition", e);
    }
  }

  public static Map<String, Object> readJson(String json) {
    try {
      return JSON.readValue(json, MAP_TYPE);
    } catch (Exception e) {
      throw new IllegalStateException("failed to deserialize definition", e);
    }
  }

  public UUID getId() { return id; }

  public UUID getSandboxId() { return sandboxId; }

  public Integer getRevision() { return revision; }

  public String getDefinition() { return definition; }

  public String getSchemaVersion() { return schemaVersion; }

  public String getStatus() { return status; }

  public String getChecksum() { return checksum; }

  public OffsetDateTime getPublishedAt() { return publishedAt; }

  public OffsetDateTime getCreatedAt() { return createdAt; }

  public OffsetDateTime getUpdatedAt() { return updatedAt; }

  @Override
  public boolean isNew() { return isNew; }

  public void markNotNew() { this.isNew = false; }
}
