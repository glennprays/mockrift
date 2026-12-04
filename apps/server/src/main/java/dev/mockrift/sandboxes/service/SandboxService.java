package dev.mockrift.sandboxes.service;

import com.fasterxml.jackson.core.type.TypeReference;
import dev.mockrift.activity.ActivityService;
import dev.mockrift.sandboxes.domain.JsonbConfig;
import dev.mockrift.sandboxes.domain.Sandbox;
import dev.mockrift.sandboxes.domain.SandboxRevision;
import dev.mockrift.sandboxes.domain.SandboxRevisionRepository;
import dev.mockrift.sandboxes.domain.SandboxRepository;
import dev.mockrift.shared.api.ApiException;
import dev.mockrift.simulation.delivery.SandboxSecretRepository;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Sandbox lifecycle + revision workflow. Invariants: slug immutable; one open
 * DRAFT per sandbox; published revisions immutable; archive is terminal.
 */
@Service
public class SandboxService {

  private final SandboxRepository sandboxes;
  private final SandboxRevisionRepository revisions;
  private final TransactionTemplate tx;
  private final DefinitionValidator validator;
  private final org.springframework.context.ApplicationEventPublisher events;
  private final Clock clock;
  private final ActivityService activity;
  private final SandboxSecretRepository secrets;
  private final java.security.SecureRandom random = new java.security.SecureRandom();
  private final org.springframework.jdbc.core.JdbcTemplate jdbc;
  private final ReceiverHostValidator receiverHosts;

  /** Highest published and open-draft revision numbers of a mock; null when there is none. */
  public record RevisionSummary(Integer liveRevision, Integer draftRevision) {
    public static final RevisionSummary NONE = new RevisionSummary(null, null);
  }

  /** A new mock plus its signing secret, which exists in plaintext only in this return value. */
  public record Created(Sandbox sandbox, String signingSecret) {}

  public SandboxService(SandboxRepository sandboxes, SandboxRevisionRepository revisions,
      TransactionTemplate tx, DefinitionValidator validator,
      org.springframework.context.ApplicationEventPublisher events, Clock clock,
      ActivityService activity, SandboxSecretRepository secrets,
      org.springframework.jdbc.core.JdbcTemplate jdbc, ReceiverHostValidator receiverHosts) {
    this.receiverHosts = receiverHosts;
    this.jdbc = jdbc;
    this.activity = activity;
    this.secrets = secrets;
    this.sandboxes = sandboxes;
    this.revisions = revisions;
    this.tx = tx;
    this.validator = validator;
    this.events = events;
    this.clock = clock;
  }

  private OffsetDateTime now() {
    return OffsetDateTime.now(clock);
  }

  /** Creates the mock and generates its 32-byte signing secret; both commit together. */
  public Created create(String slug, String name) {
    return create(slug, name, null);
  }

  /** Slug check shared by every creation path; the suggestion is the first free address derived from {@code base}. */
  public record SlugCheck(String slug, boolean available, String suggestion) {}

  public SlugCheck checkSlug(String name) {
    String slug = Slugs.slugify(name);
    boolean taken = !slug.isEmpty() && sandboxes.existsBySlug(slug);
    return new SlugCheck(slug, !slug.isEmpty() && !taken,
        slug.isEmpty() ? "" : Slugs.firstFree(slug, sandboxes::existsBySlug));
  }

  /**
   * Creates the mock, its generated signing secret and, when a definition is given, its first draft in one
   * transaction: either all of it exists afterwards or none of it.
   */
  public Created create(String slug, String name, Map<String, Object> firstDraft) {
    validateSlug(slug);
    if (sandboxes.existsBySlug(slug)) {
      throw ApiException.conflict("DUPLICATE_SLUG", "the address '" + slug + "' is taken; try '"
          + Slugs.firstFree(slug, sandboxes::existsBySlug) + "'");
    }
    String secret = newSigningSecret();
    return tx.execute(status -> {
      Sandbox sandbox = Sandbox.create(slug, name, now());
      Sandbox saved = sandboxes.save(sandbox);
      saved.markNotNew();
      secrets.put(saved.getId(), secret, now());
      activity.record("mock.create", saved.getId(), Map.of("slug", slug, "name", name));
      if (firstDraft != null) {
        revisions.save(SandboxRevision.newDraft(saved.getId(), 1, firstDraft, JsonbConfig.checksum(firstDraft), now()));
        activity.record("draft.create", saved.getId(), Map.of("revision", 1));
      }
      return new Created(saved, secret);
    });
  }

  /** Replaces the signing secret and returns the new value once. Deliveries sign with the current secret at send time. */
  public String rotateSigningSecret(UUID id) {
    get(id);
    String secret = newSigningSecret();
    tx.executeWithoutResult(status -> {
      secrets.put(id, secret, now());
      activity.record("signing_secret.rotate", id, Map.of());
    });
    return secret;
  }

  /** Legacy operator-supplied secret (write-only endpoint kept for existing clients). */
  public void setSigningSecret(UUID id, String secret) {
    get(id);
    tx.executeWithoutResult(status -> {
      secrets.put(id, secret, now());
      activity.record("signing_secret.set", id, Map.of());
    });
  }

  private String newSigningSecret() {
    byte[] raw = new byte[32];
    random.nextBytes(raw);
    return "whsec_" + java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
  }

  public List<Sandbox> list(String status, int page, int size) {
    // offset pagination; status filter: ACTIVE default, ARCHIVED when requested, ALL for both
    return streamAll(status)
        .skip((long) page * size)
        .limit(size)
        .toList();
  }

  public long count(String status) {
    return streamAll(status).count();
  }

  private java.util.stream.Stream<Sandbox> streamAll(String status) {
    java.lang.Iterable<Sandbox> all = sandboxes.findAll();
    java.util.Spliterator<Sandbox> it = all.spliterator();
    // Default (no param) lists ACTIVE only; ALL is explicit (plan PR-A §4).
    boolean unfiltered = status != null && "ALL".equalsIgnoreCase(status);
    boolean defaultActive = status == null || status.isBlank();
    return java.util.stream.StreamSupport.stream(it, false)
        .filter(s -> unfiltered
            || (defaultActive ? "ACTIVE".equalsIgnoreCase(s.getStatus()) : s.getStatus().equalsIgnoreCase(status)));
  }

  /** Live (latest published) and draft revision per mock in one query; mocks without revisions are absent. */
  public Map<UUID, RevisionSummary> revisionSummaries(java.util.Collection<UUID> ids) {
    if (ids.isEmpty()) {
      return Map.of();
    }
    Map<UUID, RevisionSummary> out = new HashMap<>();
    UUID[] array = ids.toArray(UUID[]::new);
    jdbc.execute((java.sql.Connection con) -> {
      try (java.sql.PreparedStatement ps = con.prepareStatement(
          "SELECT sandbox_id, max(revision) FILTER (WHERE status = 'PUBLISHED'), "
              + "max(revision) FILTER (WHERE status = 'DRAFT') FROM sandbox_revisions "
              + "WHERE sandbox_id = ANY (?) GROUP BY sandbox_id")) {
        ps.setArray(1, con.createArrayOf("uuid", array));
        try (java.sql.ResultSet rs = ps.executeQuery()) {
          while (rs.next()) {
            out.put(rs.getObject(1, UUID.class), new RevisionSummary((Integer) rs.getObject(2), (Integer) rs.getObject(3)));
          }
        }
      }
      return null;
    });
    return out;
  }

  public RevisionSummary revisionSummary(UUID id) {
    return revisionSummaries(List.of(id)).getOrDefault(id, RevisionSummary.NONE);
  }

  public Sandbox get(UUID id) {
    return sandboxes.findById(id)
        .orElseThrow(() -> ApiException.notFound("sandbox " + id + " not found"));
  }

  public Sandbox rename(UUID id, String name, Boolean slugAttempted) {
    Sandbox s = get(id);
    if (slugAttempted != null && slugAttempted) {
      throw ApiException.badRequest("SLUG_IMMUTABLE", "slug is immutable after creation");
    }
    if (name != null) {
      s.setName(name);
      tx.executeWithoutResult(status -> {
        sandboxes.save(s);
        activity.record("mock.rename", id, Map.of("name", name));
      });
    }
    return s;
  }

  public Sandbox archive(UUID id) {
    Sandbox s = get(id);
    if (s.isArchived()) {
      throw ApiException.conflict("SANDBOX_ARCHIVED", "sandbox is already archived");
    }
    s.archive(now());
    Sandbox saved = tx.execute(status -> {
      Sandbox archived = sandboxes.save(s);
      activity.record("mock.archive", id, Map.of("slug", s.getSlug()));
      return archived;
    });
    events.publishEvent(new dev.mockrift.simulation.service.ServingEvent(id,
        dev.mockrift.simulation.service.ServingEvent.Type.ARCHIVE));
    return saved;
  }

  // --- revisions ---

  public SandboxRevision createDraft(UUID sandboxId, Integer fromRevision) {
    Sandbox sandbox = get(sandboxId);
    if (sandbox.isArchived()) {
      throw ApiException.conflict("SANDBOX_ARCHIVED", "cannot draft in an archived sandbox");
    }
    if (revisions.findFirstBySandboxIdAndStatusOrderByRevisionDesc(sandboxId, SandboxRevision.STATUS_DRAFT).isPresent()) {
      throw ApiException.conflict("DRAFT_ALREADY_OPEN", "an open draft already exists for this sandbox");
    }
    Map<String, Object> definition;
    if (fromRevision != null) {
      SandboxRevision source = revisions.findBySandboxIdAndRevision(sandboxId, fromRevision)
          .orElseThrow(() -> ApiException.notFound("revision " + fromRevision + " not found"));
      definition = deepCopy(source.definitionAsMap());
    } else {
      definition = freshDefinition(sandbox.getName());
    }
    int next = revisions.findBySandboxIdOrderByRevisionDesc(sandboxId).stream()
        .findFirst()
        .map(r -> r.getRevision() + 1)
        .orElse(1);
    return tx.execute(status -> {
      SandboxRevision draft = revisions.save(
          SandboxRevision.newDraft(sandboxId, next, definition, JsonbConfig.checksum(definition), now()));
      activity.record("draft.create", sandboxId, Map.of("revision", next));
      return draft;
    });
  }

  public List<SandboxRevision> revisions(UUID sandboxId) {
    get(sandboxId);
    return revisions.findBySandboxIdOrderByRevisionDesc(sandboxId);
  }

  public SandboxRevision revision(UUID sandboxId, int revision) {
    get(sandboxId);
    return revisions.findBySandboxIdAndRevision(sandboxId, revision)
        .orElseThrow(() -> ApiException.notFound("revision " + revision + " not found"));
  }

  public SandboxRevision updateDraft(UUID sandboxId, int revision, long expectedUpdatedAtEpochMillis,
      Map<String, Object> definition, String checksum) {
    SandboxRevision r = revision(sandboxId, revision);
    if (!r.isDraft()) {
      throw ApiException.conflict("REVISION_IMMUTABLE", "revision " + revision + " is published and immutable");
    }
    long actual = r.getUpdatedAt().toInstant().toEpochMilli();
    if (actual != expectedUpdatedAtEpochMillis) {
      throw new ApiException(org.springframework.http.HttpStatus.PRECONDITION_FAILED, "PRECONDITION_FAILED",
          "stale draft: expected If-Match " + actual + " but got " + expectedUpdatedAtEpochMillis);
    }
    r.applyDefinition(definition, checksum, now());
    return tx.execute(status -> {
      SandboxRevision saved = revisions.save(r);
      activity.record("draft.save", sandboxId, Map.of("revision", revision, "checksum", checksum));
      return saved;
    });
  }

  /** What publishing this draft would do, without doing it. */
  public record PublishPreview(String classification, List<PublishClassifier.Change> changes, int liveItems,
      boolean needsConfirmation, String checksum, Integer liveRevision) {}

  public PublishPreview previewPublish(UUID sandboxId, int revision) {
    SandboxRevision draft = revision(sandboxId, revision);
    SandboxRevision live = revisions.findFirstBySandboxIdAndStatusOrderByRevisionDesc(sandboxId, SandboxRevision.STATUS_PUBLISHED)
        .orElse(null);
    PublishClassifier.Diff diff = PublishClassifier.diff(live == null ? null : live.definitionAsMap(), draft.definitionAsMap());
    int items = activeItems(sandboxId);
    return new PublishPreview(diff.classification().wire(), diff.changes(), items,
        diff.classification() == PublishClassifier.Class.STATE && items > 0,
        PublishClassifier.checksum(draft.definitionAsMap()), live == null ? null : live.getRevision());
  }

  private int activeItems(UUID sandboxId) {
    Integer n = jdbc.queryForObject(
        "SELECT COALESCE(SUM(instance_count), 0) FROM simulation_runs WHERE sandbox_id = ? AND status = 'ACTIVE'",
        Integer.class, sandboxId);
    return n == null ? 0 : n;
  }

  public SandboxRevision publish(UUID sandboxId, int revision) {
    return publish(sandboxId, revision, null);
  }

  /**
   * Publishes a draft. A change that alters state flows clears the run, so when items exist it must be confirmed:
   * pass the checksum from the preview. A hot change keeps the run and its items.
   */
  public SandboxRevision publish(UUID sandboxId, int revision, String confirmChecksum) {
    PublishPreview preview = previewPublish(sandboxId, revision);
    if (preview.needsConfirmation() && !preview.checksum().equals(confirmChecksum)) {
      throw ApiException.conflict("PUBLISH_NEEDS_CONFIRMATION", "this change restarts the mock and clears "
          + preview.liveItems() + " items; review the changes and confirm");
    }
    boolean keepState = "hot".equals(preview.classification()) && preview.liveRevision() != null;
    SandboxRevision r = revision(sandboxId, revision);
    if (!r.isDraft()) {
      throw ApiException.conflict("REVISION_IMMUTABLE", "revision " + revision + " is already published");
    }
    DefinitionValidator.ValidationResult vr = validator.validate(r.definitionAsMap());
    if (!vr.valid()) {
      throw new ValidationException(vr.errors());
    }
    List<DefinitionValidator.ValidationError> receiverErrors = receiverHosts.check(r.definitionAsMap());
    if (!receiverErrors.isEmpty()) {
      throw new ValidationException(receiverErrors);
    }
    assignEndpointIds(r);
    r.publish(now());
    SandboxRevision saved = tx.execute(status -> {
      SandboxRevision published = revisions.save(r);
      activity.record("mock.publish", sandboxId, Map.of("revision", revision, "classification", preview.classification(),
          "itemsCleared", keepState ? 0 : preview.liveItems()));
      return published;
    });
    events.publishEvent(new dev.mockrift.simulation.service.ServingEvent(sandboxId,
        dev.mockrift.simulation.service.ServingEvent.Type.PUBLISH, keepState));
    return saved;
  }

  /**
   * Stable endpoint ids (ep-1, ep-2, ...). Existing ids are kept; a new endpoint gets the next number above every id
   * that appears anywhere in this mock's history (all revisions, plus this draft), so an id is never reused after its
   * endpoint was deleted and request-log references to an old endpoint stay unambiguous. Duplicate ids inside one
   * definition are refused with a pointer to the second occurrence.
   */
  private void assignEndpointIds(SandboxRevision r) {
    Map<String, Object> def = r.definitionAsMap();
    Object endpointsObj = def.get("endpoints");
    if (!(endpointsObj instanceof List<?> endpoints)) {
      return;
    }
    java.util.Set<String> seen = new java.util.HashSet<>();
    List<DefinitionValidator.ValidationError> duplicates = new ArrayList<>();
    for (int i = 0; i < endpoints.size(); i++) {
      if (endpoints.get(i) instanceof Map<?, ?> ep && ep.get("id") instanceof String id && !seen.add(id)) {
        duplicates.add(new DefinitionValidator.ValidationError("/endpoints/" + i + "/id", "DUPLICATE_ENDPOINT_ID",
            "endpoint id '" + id + "' is used twice"));
      }
    }
    if (!duplicates.isEmpty()) {
      throw new ValidationException(duplicates);
    }
    int highest = highestEndpointNumber(def);
    for (SandboxRevision other : revisions.findBySandboxIdOrderByRevisionDesc(r.getSandboxId())) {
      if (other.getId().equals(r.getId())) {
        continue;
      }
      highest = Math.max(highest, highestEndpointNumber(other.definitionAsMap()));
    }
    List<Map<String, Object>> mutable = new ArrayList<>();
    for (Object epObj : endpoints) {
      if (epObj instanceof Map<?, ?> ep) {
        @SuppressWarnings("unchecked")
        Map<String, Object> epMap = new LinkedHashMap<>((Map<String, Object>) ep);
        if (!(epMap.get("id") instanceof String)) {
          epMap.put("id", "ep-" + ++highest);
        }
        mutable.add(epMap);
      }
    }
    def.put("endpoints", mutable);
    r.applyDefinition(def, JsonbConfig.checksum(def), now());
  }

  private static int highestEndpointNumber(Map<String, Object> definition) {
    int highest = 0;
    if (definition.get("endpoints") instanceof List<?> endpoints) {
      for (Object epObj : endpoints) {
        if (epObj instanceof Map<?, ?> ep && ep.get("id") instanceof String id && id.matches("ep-[0-9]+")) {
          highest = Math.max(highest, Integer.parseInt(id.substring(3)));
        }
      }
    }
    return highest;
  }

  public DefinitionValidator.ValidationResult validateRevision(UUID sandboxId, int revision) {
    SandboxRevision r = revision(sandboxId, revision);
    return validator.validate(r.definitionAsMap());
  }

  /** Carries pointer-anchored validation errors; rendered as 422 VALIDATION_ERROR. */
  public static final class ValidationException extends RuntimeException {
    public final List<DefinitionValidator.ValidationError> errors;

    public ValidationException(List<DefinitionValidator.ValidationError> errors) {
      super("definition failed validation");
      this.errors = errors;
    }
  }

  public void requireSandboxActive(UUID sandboxId) {
    if (get(sandboxId).isArchived()) {
      throw ApiException.conflict("SANDBOX_ARCHIVED", "sandbox is archived");
    }
  }

  static Map<String, Object> freshDefinition(String sandboxName) {
    Map<String, Object> def = new HashMap<>();
    def.put("schemaVersion", "0.2");
    def.put("name", sandboxName + " mock");
    def.put("endpoints", List.of());
    return def;
  }

  static Map<String, Object> deepCopy(Map<String, Object> source) {
    return SandboxRevision.readJson(SandboxRevision.writeJson(source));
  }

  private static void validateSlug(String slug) {
    if (slug == null || !slug.matches("^[a-z0-9-]+$")) {
      throw ApiException.badRequest("INVALID_SLUG", "slug must match ^[a-z0-9-]+$");
    }
    if (slug.length() > 63) {
      throw ApiException.badRequest("INVALID_SLUG", "slug must be at most 63 characters");
    }
  }
}
