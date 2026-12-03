package dev.mockrift.sandboxes.domain;

import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.data.annotation.Id;
import org.springframework.data.relational.core.mapping.Table;

@Table("sandboxes")
public class Sandbox implements org.springframework.data.domain.Persistable<UUID> {

  @Id
  private UUID id;

  private String slug;

  private String name;

  private String status;

  private OffsetDateTime createdAt;

  private OffsetDateTime updatedAt;

  @org.springframework.data.annotation.Transient
  private boolean isNew;

  public static Sandbox create(String slug, String name, OffsetDateTime now) {
    Sandbox s = new Sandbox();
    s.id = UUID.randomUUID();
    s.slug = slug;
    s.name = name;
    s.status = "ACTIVE";
    s.createdAt = now;
    s.updatedAt = s.createdAt;
    s.isNew = true;
    return s;
  }

  public UUID getId() { return id; }

  public String getSlug() { return slug; }

  public String getName() { return name; }

  public void setName(String name) { this.name = name; }

  public String getStatus() { return status; }

  public boolean isArchived() { return "ARCHIVED".equals(status); }

  public void archive(OffsetDateTime now) {
    this.status = "ARCHIVED";
    this.updatedAt = now;
  }

  public OffsetDateTime getCreatedAt() { return createdAt; }

  public OffsetDateTime getUpdatedAt() { return updatedAt; }

  @Override
  public boolean isNew() { return isNew; }

  /** Loaded rows are not new; DB-triggered re-save becomes an UPDATE. */
  public void markNotNew() { this.isNew = false; }
}
