package dev.mockrift.mocks;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.mockrift.activity.ActivityService;
import dev.mockrift.sandboxes.service.Slugs;
import dev.mockrift.shared.api.ApiException;
import dev.mockrift.shared.security.ActorContext;
import dev.mockrift.shared.security.SecretCipher;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Mocks, their items and immutable revisions (ADR-0015). Every write goes through {@link #commit}: lock the mock
 * row, check, apply, compile the new snapshot inside the transaction, write the revision. A save to one item never
 * conflicts with a save to another; a failed compile or validation rolls the whole write back and the live
 * snapshot is untouched.
 */
@Service
public class MockService {

  public static final String KIND_MOCK = "mock";
  private static final List<String> KINDS = List.of("endpoint", "resource", "scenario");
  private static final JsonNodeFactory F = JsonNodeFactory.instance;
  private static final ObjectMapper MAPPER = new ObjectMapper();

  /** One item as stored. */
  record Stored(String kind, String id, JsonNode body, int touchedRevision, String updatedBy, OffsetDateTime updatedAt) {}

  /** The whole mutable state of a mock inside one transaction. */
  static final class State {
    UUID id;
    int currentRevision;
    ObjectNode mock;
    final Map<String, Map<String, Stored>> items = new LinkedHashMap<>();

    Map<String, Stored> of(String kind) {
      return items.computeIfAbsent(kind, k -> new LinkedHashMap<>());
    }

    Stored find(String kind, String id) {
      return of(kind).get(id);
    }
  }

  /** A change to apply: body null deletes. */
  record Change(String kind, String id, JsonNode body) {}

  public record SaveRequest(Integer baseRevision, Object item, Boolean force, Boolean confirmReset) {
    JsonNode itemTree() {
      return item == null ? null : tree(item);
    }
  }

  /** item is a plain value (map) so the HTTP layer can serialize it. */
  public record SaveResult(Object item, int revision, boolean created) {
    static SaveResult of(JsonNode item, int revision, boolean created) {
      return new SaveResult(item == null ? null : plain(item), revision, created);
    }
  }

  public record Summary(UUID id, String slug, String name, int currentRevision, String updatedAt, String lastBy,
      boolean requireAccessKey) {}

  public record Created(Summary mock, String signingSecret) {}

  public record RevisionInfo(int number, String kind, String by, String at, Object itemsChanged) {}

  public record ItemRef(String kind, String id) {}

  private final JdbcTemplate jdbc;
  private final TransactionTemplate tx;
  private final ItemValidator validator;
  private final ActivityService activity;
  private final Clock clock;
  private final SecretCipher cipher;
  private final MockSnapshots snapshots;
  private final ApplicationEventPublisher events;
  private final Receivers receiverPolicy;
  private final SecureRandom random = new SecureRandom();

  public MockService(JdbcTemplate jdbc, TransactionTemplate tx, ItemValidator validator, ActivityService activity,
      Clock clock, SecretCipher cipher, MockSnapshots snapshots, ApplicationEventPublisher events, Receivers receiverPolicy) {
    this.receiverPolicy = receiverPolicy;
    this.jdbc = jdbc;
    this.tx = tx;
    this.validator = validator;
    this.activity = activity;
    this.clock = clock;
    this.cipher = cipher;
    this.snapshots = snapshots;
    this.events = events;
  }

  // ---- reads --------------------------------------------------------------------------------------------------

  public List<Summary> list() {
    return jdbc.query("SELECT m.id, m.slug, m.name, m.current_revision, m.updated_at, m.require_access_key, "
            + "(SELECT r.by_name FROM mock_revisions r WHERE r.mock_id = m.id AND r.number = m.current_revision) "
            + "FROM mocks m ORDER BY lower(m.name), m.id",
        (rs, i) -> new Summary(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getInt(4),
            rs.getObject(5, OffsetDateTime.class).toString(), rs.getString(7), rs.getBoolean(6)));
  }

  public Summary summary(UUID id) {
    return list().stream().filter(s -> s.id().equals(id)).findFirst()
        .orElseThrow(() -> ApiException.notFound("No such mock."));
  }

  /** The mock's items as the editor loads them: endpoints, resources, scenarios, with the revision that last touched each. */
  public ObjectNode view(UUID id) {
    State s = load(id, false);
    ObjectNode out = F.objectNode();
    out.set("mock", mockJson(s));
    out.put("currentRevision", s.currentRevision);
    for (String kind : KINDS) {
      ArrayNode arr = out.putArray(kind + "s");
      s.of(kind).values().forEach(st -> {
        ObjectNode o = ((ObjectNode) st.body().deepCopy());
        o.put("touchedRevision", st.touchedRevision());
        o.put("updatedBy", st.updatedBy());
        o.put("updatedAt", st.updatedAt().toString());
        arr.add(o);
      });
    }
    return out;
  }

  private ObjectNode mockJson(State s) {
    ObjectNode m = s.mock.deepCopy();
    m.put("id", s.id.toString());
    return m;
  }

  public List<RevisionInfo> revisions(UUID mockId, int limit) {
    return jdbc.query("SELECT number, kind, by_name, at, items_changed::text FROM mock_revisions WHERE mock_id = ? "
            + "ORDER BY number DESC LIMIT ?",
        (rs, i) -> new RevisionInfo(rs.getInt(1), rs.getString(2), rs.getString(3),
            rs.getObject(4, OffsetDateTime.class).toString(), plain(parse(rs.getString(5)))), mockId, limit);
  }

  public JsonNode revisionSnapshot(UUID mockId, int number) {
    return jdbc.query("SELECT snapshot::text FROM mock_revisions WHERE mock_id = ? AND number = ?",
        (rs, i) -> parse(rs.getString(1)), mockId, number).stream().findFirst()
        .orElseThrow(() -> ApiException.notFound("No such revision."));
  }

  // ---- create / rename ----------------------------------------------------------------------------------------

  /** Creates an empty mock (revision 1) and its signing secret, shown once. */
  public Created create(String name, String requestedSlug) {
    String clean = name == null ? "" : name.trim();
    if (clean.isEmpty() || clean.length() > 200) {
      throw validation(new FieldError("name", "Name the mock (200 characters at most)."));
    }
    String base = requestedSlug == null || requestedSlug.isBlank() ? Slugs.slugify(clean) : requestedSlug.trim();
    if (!ItemValidator.SLUG.matcher(base).matches()) {
      throw validation(new FieldError("slug", "The address uses lower case letters, digits and dashes."));
    }
    String secret = newSigningSecret();
    return tx.execute(status -> {
      String slug = requestedSlug == null || requestedSlug.isBlank()
          ? Slugs.firstFree(base, s -> slugTaken(s, null)) : base;
      if (slugTaken(slug, null)) {
        throw new ApiException(HttpStatus.CONFLICT, "SLUG_TAKEN",
            "The address " + slug + " is taken. Try " + Slugs.firstFree(slug, s -> slugTaken(s, null)) + ".");
      }
      UUID id = UUID.randomUUID();
      OffsetDateTime now = OffsetDateTime.now(clock);
      jdbc.update("INSERT INTO mocks (id, slug, name, signing_secret_enc, current_revision, created_at, updated_at) "
              + "VALUES (?, ?, ?, ?, 1, ?, ?)", id, slug, clean,
          cipher.encrypt(SecretCipher.Purpose.SIGNING_SECRET, id.toString(), secret), now, now);
      State s = new State();
      s.id = id;
      s.currentRevision = 1;
      s.mock = F.objectNode();
      s.mock.put("slug", slug);
      s.mock.put("name", clean);
      s.mock.putArray("receivers");
      JsonNode snapshot = snapshot(s);
      jdbc.update("INSERT INTO mock_revisions (mock_id, number, kind, by_name, at, items_changed, snapshot) "
              + "VALUES (?, 1, 'create', ?, ?, '[]'::jsonb, ?::jsonb)", id, actor(), now, snapshot.toString());
      activity.record("mock.create", id, Map.of("slug", slug, "name", clean));
      afterCommit(id, CompiledMock.compile(snapshot, id, 1));
      return new Created(summary(id), secret);
    });
  }

  /** Renames the mock and optionally moves its address; one revision. */
  public SaveResult updateMock(UUID id, SaveRequest req) {
    JsonNode in = req.itemTree();
    if (in == null || !in.isObject()) {
      throw validation(new FieldError("item", "The item must be an object."));
    }
    return tx.execute(status -> {
      State s = load(id, true);
      List<FieldError> errors = new ArrayList<>();
      String name = in.path("name").asText(s.mock.path("name").asText()).trim();
      if (name.isEmpty() || name.length() > 200) {
        errors.add(new FieldError("name", "Name the mock (200 characters at most)."));
      }
      String slug = in.path("slug").asText(s.mock.path("slug").asText()).trim();
      if (!ItemValidator.SLUG.matcher(slug).matches()) {
        errors.add(new FieldError("slug", "The address uses lower case letters, digits and dashes."));
      } else if (!slug.equals(s.mock.path("slug").asText()) && slugTaken(slug, id)) {
        errors.add(new FieldError("slug", "The address " + slug + " is taken."));
      }
      JsonNode receivers = in.has("receivers") ? receiversOrErrors(in.get("receivers"), errors)
          : s.mock.path("receivers");
      if (!errors.isEmpty()) {
        throw validation(errors);
      }
      ObjectNode body = F.objectNode();
      body.put("slug", slug);
      body.put("name", name);
      body.set("receivers", receivers);
      commit(s, List.of(new Change(KIND_MOCK, id.toString(), body)), "save", false);
      return SaveResult.of(body, s.currentRevision, false);
    });
  }

  /** Receiver URLs; host policy is enforced by {@link MockReceivers} in the webhooks slice. */
  private JsonNode receiversOrErrors(JsonNode in, List<FieldError> errors) {
    ArrayNode out = F.arrayNode();
    if (!in.isArray()) {
      errors.add(new FieldError("receivers", "Receivers are a list of URLs."));
      return out;
    }
    java.util.Set<String> seen = new java.util.HashSet<>();
    for (int i = 0; i < in.size(); i++) {
      String url = in.get(i).asText("").trim();
      String problem = receiverPolicy.problem(url);
      if (problem != null) {
        errors.add(new FieldError("receivers[" + i + "]", problem));
      } else if (seen.add(url)) {
        out.add(url);
      }
    }
    return out;
  }

  // ---- item save / delete -------------------------------------------------------------------------------------

  public SaveResult create(UUID mockId, String kind, SaveRequest req) {
    requireKind(kind);
    return tx.execute(status -> {
      State s = load(mockId, true);
      String id = UUID.randomUUID().toString();
      JsonNode item = validated(s, kind, id, req.itemTree());
      commit(s, List.of(new Change(kind, id, item)), "save", flag(req.confirmReset()));
      return SaveResult.of(item, s.currentRevision, true);
    });
  }

  public SaveResult update(UUID mockId, String kind, String id, SaveRequest req) {
    requireKind(kind);
    UUID.fromString(id);
    return tx.execute(status -> {
      State s = load(mockId, true);
      Stored current = s.find(kind, id);
      if (current == null) {
        throw ApiException.notFound("This " + kind + " no longer exists.");
      }
      boolean force = flag(req.force());
      if (req.baseRevision() == null) {
        throw ApiException.badRequest("BASE_REVISION_REQUIRED", "Send the revision your changes are based on.");
      }
      if (!force && current.touchedRevision() > req.baseRevision()) {
        ObjectNode theirs = current.body().deepCopy();
        ObjectNode detail = F.objectNode();
        detail.set("item", theirs);
        detail.put("revision", current.touchedRevision());
        detail.put("by", current.updatedBy());
        detail.put("at", current.updatedAt().toString());
        throw new ApiException(HttpStatus.CONFLICT, "SAVE_CONFLICT",
            current.updatedBy() + " saved this " + java.time.Duration.between(current.updatedAt(), OffsetDateTime.now(clock)).toMinutes()
                + " min ago.", List.of(plain(detail)));
      }
      JsonNode item = validated(s, kind, id, req.itemTree());
      commit(s, List.of(new Change(kind, id, item)), "save", flag(req.confirmReset()), force);
      return SaveResult.of(item, s.currentRevision, false);
    });
  }

  public int delete(UUID mockId, String kind, String id, boolean confirmReset) {
    requireKind(kind);
    return tx.execute(status -> {
      State s = load(mockId, true);
      if (s.find(kind, id) == null) {
        throw ApiException.notFound("This " + kind + " no longer exists.");
      }
      commit(s, List.of(new Change(kind, id, null)), "save", confirmReset);
      return s.currentRevision;
    });
  }

  private JsonNode validated(State s, String kind, String id, JsonNode raw) {
    ItemValidator.Result r = validator.validate(kind, raw, id, context(s));
    if (!r.errors().isEmpty()) {
      throw validation(r.errors());
    }
    return r.item();
  }

  private ItemValidator.Context context(State s) {
    return new ItemValidator.Context(bodies(s, "endpoint"), bodies(s, "resource"), bodies(s, "scenario"));
  }

  private static Map<String, JsonNode> bodies(State s, String kind) {
    Map<String, JsonNode> out = new LinkedHashMap<>();
    s.of(kind).forEach((id, st) -> out.put(id, st.body()));
    return out;
  }

  public record NewItem(String kind, Object item) {}

  /** Creates several items as one revision (templates, CRUD endpoints, imports); later items may refer to earlier ones. */
  public SaveResult createMany(UUID mockId, List<NewItem> inputs, String revisionKind, boolean confirmReset) {
    if (inputs.isEmpty()) {
      throw ApiException.badRequest("BAD_REQUEST", "Nothing to create.");
    }
    return tx.execute(status -> {
      State s = load(mockId, true);
      List<Change> changes = new ArrayList<>();
      for (NewItem in : inputs) {
        requireKind(in.kind());
        String id = UUID.randomUUID().toString();
        JsonNode item = validatedAgainst(s, in.kind(), id, tree(in.item()), changes);
        changes.add(new Change(in.kind(), id, item));
      }
      commit(s, changes, revisionKind, confirmReset, false);
      return SaveResult.of(null, s.currentRevision, true);
    });
  }

  /** The CRUD endpoints a resource can offer, for the checkboxes shown when a resource is created. */
  public List<Map<String, Object>> crudEndpoints(UUID mockId, String resourceId) {
    State s = load(mockId, false);
    Stored res = s.find("resource", resourceId);
    if (res == null) {
      throw ApiException.notFound("No such resource.");
    }
    return CrudEndpoints.build(resourceId, res.body().path("name").asText(), s.of("endpoint").values().stream().map(Stored::body).toList());
  }

  /** An item to write with an id the caller chose: a new one, or the id of an existing item to replace. */
  public record Planned(String kind, String id, Object item) {}

  /**
   * Writes items as one revision of the given kind (template, import). A scenario's use_response {@code responseIndex}
   * is turned into the id of that endpoint's response once the endpoint has been validated, so scenarios may follow the
   * endpoints they point at.
   */
  public SaveResult savePlanned(UUID mockId, List<Planned> planned, String revisionKind, boolean confirmReset) {
    if (planned.isEmpty()) {
      throw ApiException.badRequest("BAD_REQUEST", "Nothing to save.");
    }
    return tx.execute(status -> {
      State s = load(mockId, true);
      // Endpoints and resources may name each other (a resource's change is triggered by a call to an endpoint, an
      // endpoint works on a resource), so each is first declared in its raw form and then replaced by its validated form.
      List<Change> view = new ArrayList<>();
      for (Planned p : planned) {
        requireKind(p.kind());
        if (!"scenario".equals(p.kind())) {
          view.add(new Change(p.kind(), p.id(), tree(p.item())));
        }
      }
      List<Change> changes = new ArrayList<>();
      for (Planned p : planned) {
        JsonNode raw = tree(p.item());
        if ("scenario".equals(p.kind())) {
          raw = resolveResponseIndexes(raw, view);
        }
        Change done = new Change(p.kind(), p.id(), validatedAgainst(s, p.kind(), p.id(), raw, view));
        changes.add(done);
        if ("scenario".equals(p.kind())) {
          view.add(done);
        } else {
          view.replaceAll(c -> c.id().equals(p.id()) ? done : c);
        }
      }
      commit(s, changes, revisionKind, confirmReset, false);
      return SaveResult.of(null, s.currentRevision, true);
    });
  }

  private static JsonNode resolveResponseIndexes(JsonNode scenario, List<Change> pending) {
    ObjectNode copy = scenario.deepCopy();
    for (JsonNode e : copy.path("effects")) {
      JsonNode params = e.path("params");
      if (params.has("responseIndex") && params instanceof ObjectNode p) {
        int index = p.remove("responseIndex").asInt();
        String endpointId = e.path("target").path("endpointId").asText();
        for (Change c : pending) {
          if ("endpoint".equals(c.kind()) && c.id().equals(endpointId) && index < c.body().path("responses").size()) {
            p.put("responseId", c.body().path("responses").get(index).path("id").asText());
          }
        }
      }
    }
    return copy;
  }

  /** The items of a mock as the validator sees them (copies); empty for no mock. Used to check proposals without writing. */
  public ItemValidator.Context validationContext(UUID mockId) {
    return mockId == null ? new ItemValidator.Context(new LinkedHashMap<>(), new LinkedHashMap<>(), new LinkedHashMap<>())
        : context(load(mockId, false));
  }

  /** Validates an unsaved endpoint against a mock's other items without writing; mockId null means no mock yet. */
  public ItemValidator.Result validateDraftEndpoint(UUID mockId, JsonNode raw, String existingId) {
    String id = existingId != null && ItemValidator.validUuid(existingId) ? existingId : UUID.randomUUID().toString();
    ItemValidator.Context ctx = mockId == null
        ? new ItemValidator.Context(Map.of(), Map.of(), Map.of())
        : context(load(mockId, false));
    return validator.validate("endpoint", raw, id, ctx);
  }

  // ---- restore ------------------------------------------------------------------------------------------------

  /** Restores the whole mock (items null) or only the listed items from a past revision, as a new revision. */
  public SaveResult restore(UUID mockId, int revision, List<ItemRef> only, boolean confirmReset) {
    return tx.execute(status -> {
      State s = load(mockId, true);
      JsonNode snap = revisionSnapshot(mockId, revision);
      List<Change> changes = new ArrayList<>();
      for (String kind : KINDS) {
        Map<String, JsonNode> old = new LinkedHashMap<>();
        snap.path(kind + "s").forEach(n -> old.put(n.path("id").asText(), n));
        if (only == null) {
          for (var e : old.entrySet()) {
            Stored now = s.find(kind, e.getKey());
            if (now == null || !now.body().equals(e.getValue())) {
              changes.add(new Change(kind, e.getKey(), e.getValue()));
            }
          }
          for (String id : s.of(kind).keySet()) {
            if (!old.containsKey(id)) {
              changes.add(new Change(kind, id, null));
            }
          }
        } else {
          for (ItemRef ref : only) {
            if (!kind.equals(ref.kind())) {
              continue;
            }
            JsonNode body = old.get(ref.id());
            if (body == null) {
              throw ApiException.notFound("That revision does not contain this " + kind + ".");
            }
            Stored now = s.find(kind, ref.id());
            if (now == null || !now.body().equals(body)) {
              changes.add(new Change(kind, ref.id(), validatedAgainst(s, kind, ref.id(), body, changes)));
            }
          }
        }
      }
      if (only == null) {
        JsonNode oldMock = snap.path("mock");
        ObjectNode merged = s.mock.deepCopy();
        merged.set("name", oldMock.path("name"));
        merged.set("receivers", oldMock.path("receivers"));
        if (!merged.equals(s.mock)) {
          changes.add(new Change(KIND_MOCK, mockId.toString(), merged));
        }
      }
      if (changes.isEmpty()) {
        throw ApiException.conflict("NOTHING_TO_RESTORE", "That revision matches what is live now.");
      }
      commit(s, changes, "restore", confirmReset, false);
      return SaveResult.of(null, s.currentRevision, false);
    });
  }

  JsonNode validatedAgainst(State s, String kind, String id, JsonNode body, List<Change> pending) {
    State view = new State();
    view.id = s.id;
    view.mock = s.mock;
    s.items.forEach((k, v) -> view.items.put(k, new LinkedHashMap<>(v)));
    for (Change c : pending) {
      if (c.body() != null) {
        view.of(c.kind()).put(c.id(), new Stored(c.kind(), c.id(), c.body(), 0, "", OffsetDateTime.now(clock)));
      }
    }
    return validated(view, kind, id, body);
  }

  // ---- the commit core ----------------------------------------------------------------------------------------

  private void commit(State s, List<Change> changes, String revisionKind, boolean confirmReset) {
    commit(s, changes, revisionKind, confirmReset, false);
  }

  /** Must run inside the caller's transaction with the mock row locked. */
  private void commit(State s, List<Change> changes, String revisionKind, boolean confirmReset, boolean forced) {
    State next = copy(s);
    ObjectNode changed = F.objectNode();
    ArrayNode changedList = F.arrayNode();
    for (Change c : changes) {
      if (KIND_MOCK.equals(c.kind())) {
        next.mock = (ObjectNode) c.body();
        continue;
      }
      if (c.body() == null) {
        next.of(c.kind()).remove(c.id());
      } else {
        next.of(c.kind()).put(c.id(), new Stored(c.kind(), c.id(), c.body(), s.currentRevision + 1, actor(),
            OffsetDateTime.now(clock)));
      }
    }
    requireIntegrity(next, changes);

    // data that would start again
    List<ObjectNode> resets = new ArrayList<>();
    for (Change c : changes) {
      if (!"resource".equals(c.kind())) {
        continue;
      }
      Stored before = s.find("resource", c.id());
      if (before == null) {
        continue;
      }
      if (c.body() == null || resetRelevantDiffers(before.body(), c.body())) {
        ObjectNode r = resetDetail(s.id, c.id(), before.body().path("name").asText());
        if (r.path("sessions").size() > 0) {
          resets.add(r);
        }
        if (confirmReset || r.path("sessions").isEmpty()) {
          clearResourceData(s.id, c.id());
        }
      }
    }
    if (!resets.isEmpty() && !confirmReset) {
      throw new ApiException(HttpStatus.CONFLICT, "RESET_REQUIRED",
          "This changes data that will start again.", new ArrayList<>(resets.stream().map(MockService::plain).toList()));
    }

    int number = s.currentRevision + 1;
    OffsetDateTime now = OffsetDateTime.now(clock);
    for (Change c : changes) {
      if (KIND_MOCK.equals(c.kind())) {
        continue;
      }
      Map<String, Object> entry = new LinkedHashMap<>();
      Stored before = s.find(c.kind(), c.id());
      entry.put("kind", c.kind());
      entry.put("id", c.id());
      entry.put("label", label(c.kind(), c.body() != null ? c.body() : before.body()));
      entry.put("change", c.body() == null ? "deleted" : before == null ? "created" : "updated");
      changedList.add(MAPPER.valueToTree(entry));
      if (c.body() == null) {
        jdbc.update("DELETE FROM mock_items WHERE id = ?::uuid AND mock_id = ?", c.id(), s.id);
      } else if (before == null) {
        jdbc.update("INSERT INTO mock_items (id, mock_id, kind, body, touched_revision, updated_by, updated_at) "
            + "VALUES (?::uuid, ?, ?, ?::jsonb, ?, ?, ?)", c.id(), s.id, c.kind(), c.body().toString(), number, actor(), now);
      } else {
        jdbc.update("UPDATE mock_items SET body = ?::jsonb, touched_revision = ?, updated_by = ?, updated_at = ? "
            + "WHERE id = ?::uuid AND mock_id = ?", c.body().toString(), number, actor(), now, c.id(), s.id);
      }
    }
    next.currentRevision = number;
    JsonNode snapshot = snapshot(next);
    CompiledMock compiled;
    try {
      compiled = CompiledMock.compile(snapshot, s.id, number);
    } catch (CompiledMock.CompileException e) {
      throw validation(new FieldError(clashField(changes), e.getMessage() + "."));
    }
    jdbc.update("INSERT INTO mock_revisions (mock_id, number, kind, by_name, at, items_changed, snapshot) "
        + "VALUES (?, ?, ?, ?, ?, ?::jsonb, ?::jsonb)", s.id, number, revisionKind, actor(), now,
        changedList.toString(), snapshot.toString());
    jdbc.update("UPDATE mocks SET current_revision = ?, slug = ?, name = ?, receivers = ?::jsonb, updated_at = ? WHERE id = ?",
        number, next.mock.path("slug").asText(), next.mock.path("name").asText(),
        next.mock.path("receivers").toString(), now, s.id);
    for (JsonNode c : changedList) {
      activity.record(forced ? "item.force_save" : revisionKind.equals("restore") ? "item.restore" : "item.save", s.id,
          Map.of("kind", c.path("kind").asText(), "item", c.path("id").asText(), "label", c.path("label").asText(),
              "change", c.path("change").asText(), "revision", number));
    }
    if (changedList.isEmpty()) {
      activity.record("mock.update", s.id, Map.of("revision", number, "name", next.mock.path("name").asText()));
    }
    s.currentRevision = number;
    s.mock = next.mock;
    s.items.clear();
    s.items.putAll(next.items);
    afterCommit(s.id, compiled);
  }

  private static String clashField(List<Change> changes) {
    return changes.stream().anyMatch(c -> "endpoint".equals(c.kind())) ? "path" : "name";
  }

  /** Items the change did not touch must still resolve after it: no endpoint left on a deleted resource, no scenario on a vanished response. */
  private void requireIntegrity(State next, List<Change> changes) {
    java.util.Set<String> touched = new java.util.HashSet<>();
    changes.forEach(c -> touched.add(c.kind() + ":" + c.id()));
    ItemValidator.Context ctx = context(next);
    for (String kind : KINDS) {
      for (Stored st : next.of(kind).values()) {
        if (touched.contains(kind + ":" + st.id())) {
          continue;
        }
        ItemValidator.Result r = validator.validate(kind, st.body(), st.id(), ctx);
        if (!r.errors().isEmpty()) {
          throw new ApiException(HttpStatus.CONFLICT, "IN_USE",
              "The " + kind + " \"" + label(kind, st.body()) + "\" still depends on this: " + r.errors().get(0).message(),
              List.of(Map.of("kind", kind, "id", st.id(), "message", r.errors().get(0).message())));
        }
      }
    }
  }

  static boolean resetRelevantDiffers(JsonNode before, JsonNode after) {
    return !before.path("states").equals(after.path("states"))
        || !before.path("initialState").equals(after.path("initialState"))
        || !before.path("initialRecords").equals(after.path("initialRecords"));
  }

  private ObjectNode resetDetail(UUID mockId, String resourceId, String name) {
    ObjectNode out = F.objectNode();
    out.put("resourceId", resourceId);
    out.put("resourceName", name);
    ArrayNode sessions = out.putArray("sessions");
    jdbc.query("SELECT s.session_key, "
            + "(SELECT count(*) FROM mock_records r WHERE r.mock_id = s.mock_id AND r.session_key = s.session_key AND r.resource_id = ?::uuid), "
            + "(SELECT count(*) FROM mock_pending_changes p WHERE p.mock_id = s.mock_id AND p.session_key = s.session_key "
            + "AND p.resource_id = ?::uuid AND p.status = 'PENDING') "
            + "FROM mock_sessions s WHERE s.mock_id = ? ORDER BY s.session_key",
        rs -> {
          int records = rs.getInt(2);
          int pending = rs.getInt(3);
          if (records > 0 || pending > 0) {
            ObjectNode o = sessions.addObject();
            o.put("session", rs.getString(1));
            o.put("records", records);
            o.put("pending", pending);
          }
        }, resourceId, resourceId, mockId);
    return out;
  }

  /** Clears one resource's records, seeds and pending changes in every session; re-seeded from initial data on next use. */
  public void clearResourceData(UUID mockId, String resourceId) {
    jdbc.update("DELETE FROM mock_pending_changes WHERE mock_id = ? AND resource_id = ?::uuid", mockId, resourceId);
    jdbc.update("DELETE FROM mock_records WHERE mock_id = ? AND resource_id = ?::uuid", mockId, resourceId);
    jdbc.update("DELETE FROM mock_session_seeds WHERE mock_id = ? AND resource_id = ?::uuid", mockId, resourceId);
  }

  // ---- state helpers ------------------------------------------------------------------------------------------

  /** Loads the mock; {@code lock} takes the row lock that serializes writers. */
  State load(UUID id, boolean lock) {
    State s = new State();
    s.id = id;
    var row = jdbc.query("SELECT slug, name, current_revision, receivers::text FROM mocks WHERE id = ?"
            + (lock ? " FOR UPDATE" : ""),
        (rs, i) -> new Object[] {rs.getString(1), rs.getString(2), rs.getInt(3), rs.getString(4)}, id).stream()
        .findFirst().orElseThrow(() -> ApiException.notFound("No such mock."));
    s.mock = F.objectNode();
    s.mock.put("slug", (String) row[0]);
    s.mock.put("name", (String) row[1]);
    s.mock.set("receivers", parse((String) row[3]));
    s.currentRevision = (Integer) row[2];
    jdbc.query("SELECT id, kind, body::text, touched_revision, updated_by, updated_at FROM mock_items "
            + "WHERE mock_id = ? ORDER BY kind, seq",
        rs -> {
          String itemId = rs.getObject(1, UUID.class).toString();
          s.of(rs.getString(2)).put(itemId, new Stored(rs.getString(2), itemId, parse(rs.getString(3)), rs.getInt(4),
              rs.getString(5), rs.getObject(6, OffsetDateTime.class)));
        }, id);
    return s;
  }

  private static State copy(State s) {
    State n = new State();
    n.id = s.id;
    n.currentRevision = s.currentRevision;
    n.mock = s.mock.deepCopy();
    s.items.forEach((k, v) -> n.items.put(k, new LinkedHashMap<>(v)));
    return n;
  }

  JsonNode snapshot(State s) {
    ObjectNode snap = F.objectNode();
    ObjectNode m = snap.putObject("mock");
    m.put("id", s.id.toString());
    m.put("slug", s.mock.path("slug").asText());
    m.put("name", s.mock.path("name").asText());
    m.set("receivers", s.mock.path("receivers"));
    for (String kind : KINDS) {
      ArrayNode arr = snap.putArray(kind + "s");
      s.of(kind).values().forEach(st -> arr.add(st.body()));
    }
    return snap;
  }

  private void afterCommit(UUID mockId, CompiledMock compiled) {
    Runnable swap = () -> {
      snapshots.install(compiled);
      events.publishEvent(new MockChanged(mockId, compiled.revision()));
    };
    if (TransactionSynchronizationManager.isSynchronizationActive()) {
      TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
        @Override
        public void afterCommit() {
          swap.run();
        }
      });
    } else {
      swap.run();
    }
  }

  private boolean slugTaken(String slug, UUID except) {
    return Boolean.TRUE.equals(jdbc.queryForObject(
        "SELECT EXISTS (SELECT 1 FROM mocks WHERE slug = ? AND (?::uuid IS NULL OR id <> ?::uuid)) "
            + "OR EXISTS (SELECT 1 FROM sandboxes WHERE slug = ?)", Boolean.class, slug, except, except, slug));
  }

  /** The decrypted signing secret; for the delivery signer. */
  public java.util.Optional<String> signingSecret(UUID mockId) {
    return jdbc.query("SELECT signing_secret_enc FROM mocks WHERE id = ?", (rs, i) -> rs.getString(1), mockId).stream()
        .findFirst().map(c -> cipher.decrypt(SecretCipher.Purpose.SIGNING_SECRET, mockId.toString(), c));
  }

  /** Replaces the signing secret; the new value is returned once. */
  public String rotateSigningSecret(UUID mockId) {
    String secret = newSigningSecret();
    int updated = jdbc.update("UPDATE mocks SET signing_secret_enc = ? WHERE id = ?",
        cipher.encrypt(SecretCipher.Purpose.SIGNING_SECRET, mockId.toString(), secret), mockId);
    if (updated == 0) {
      throw ApiException.notFound("No such mock.");
    }
    activity.record("signing_secret.rotate", mockId, Map.of());
    return secret;
  }

  private String newSigningSecret() {
    byte[] bytes = new byte[32];
    random.nextBytes(bytes);
    return "whsec_" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
  }

  private static String label(String kind, JsonNode body) {
    return switch (kind) {
      case "endpoint" -> {
        String name = body.path("name").asText("");
        yield body.path("method").asText() + " " + body.path("path").asText() + (name.isEmpty() ? "" : "");
      }
      default -> body.path("name").asText(kind);
    };
  }

  private static void requireKind(String kind) {
    if (!KINDS.contains(kind)) {
      throw ApiException.badRequest("BAD_REQUEST", "Kind must be endpoint, resource or scenario.");
    }
  }

  private static boolean flag(Boolean b) {
    return Boolean.TRUE.equals(b);
  }

  private static String actor() {
    return ActorContext.current().name();
  }

  static ApiException validation(FieldError error) {
    return validation(List.of(error));
  }

  static ApiException validation(List<FieldError> errors) {
    return new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION", errors.get(0).message(),
        new ArrayList<>(errors));
  }

  /** Jackson 3 (the HTTP layer) cannot serialize Jackson 2 trees; error details and views cross as plain values. */
  public static Object plain(JsonNode node) {
    return MAPPER.convertValue(node, Object.class);
  }

  public static JsonNode tree(Object value) {
    return value == null ? F.nullNode() : MAPPER.valueToTree(value);
  }

  private static JsonNode parse(String json) {
    try {
      return MAPPER.readTree(json);
    } catch (java.io.IOException e) {
      throw new IllegalStateException("stored JSON is unreadable", e);
    }
  }
}
