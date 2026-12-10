package dev.mockrift.mocks;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Record state changes. Scheduled changes live in mock_pending_changes and survive restarts; a worker claims due
 * rows with FOR UPDATE SKIP LOCKED and, in the same transaction, updates the record, writes the emitted event to
 * mock_events and schedules the next change from the new state. A change applies only if the record is still in the
 * state it was scheduled from; otherwise it is skipped.
 */
@Service
public class StateMachine {

  private static final Logger log = LoggerFactory.getLogger(StateMachine.class);
  private static final ObjectMapper MAPPER = new ObjectMapper();

  private final JdbcTemplate jdbc;
  private final TransactionTemplate tx;
  private final Clock clock;
  private final RecordStore records;
  private final MockSnapshots snapshots;
  private final ScenarioService scenarios;

  public StateMachine(JdbcTemplate jdbc, TransactionTemplate tx, Clock clock, RecordStore records, MockSnapshots snapshots,
      ScenarioService scenarios) {
    this.jdbc = jdbc;
    this.tx = tx;
    this.clock = clock;
    this.records = records;
    this.snapshots = snapshots;
    this.scenarios = scenarios;
  }

  /** Schedules every time-based change that starts from {@code state}. */
  public void scheduleFrom(UUID mockId, String session, JsonNode resource, String recordId, String state) {
    scheduleFrom(mockId, session, resource, recordId, state, List.of());
  }

  /** The scenario names (header) that were in force when the record was created travel with its pending changes. */
  public void scheduleFrom(UUID mockId, String session, JsonNode resource, String recordId, String state, List<String> scenarioNames) {
    if (state == null) {
      return;
    }
    OffsetDateTime now = OffsetDateTime.now(clock);
    for (JsonNode c : resource.path("stateChanges")) {
      if (state.equals(c.path("from").asText()) && "after".equals(c.path("trigger").path("type").asText())) {
        jdbc.update("INSERT INTO mock_pending_changes (id, mock_id, session_key, resource_id, record_id, state_change_id, "
                + "expected_state, target_state, emits, due_at, scenarios) VALUES (?, ?, ?, ?::uuid, ?, ?::uuid, ?, ?, ?, ?, ?::jsonb)",
            UUID.randomUUID(), mockId, session, resource.path("id").asText(), recordId, c.path("id").asText(), state,
            c.path("to").asText(), c.hasNonNull("emits") ? c.get("emits").asText() : null,
            now.plusNanos(c.path("trigger").path("afterMs").asLong(0) * 1_000_000L), MAPPER.valueToTree(scenarioNames).toString());
      }
    }
  }

  /** Moves a record to a state now, emitting the event of the matching change, and schedules what follows. */
  public void moveTo(UUID mockId, String session, JsonNode resource, String recordId, String from, String to, String emits) {
    moveTo(mockId, session, resource, recordId, from, to, emits, List.of());
  }

  public void moveTo(UUID mockId, String session, JsonNode resource, String recordId, String from, String to, String emits,
      List<String> scenarioNames) {
    records.updateState(mockId, session, resource.path("id").asText(), recordId, to);
    jdbc.update("INSERT INTO mock_state_changes (id, mock_id, session_key, resource_name, record_id, from_state, to_state, emits, scenarios, occurred_at) "
            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?)", UUID.randomUUID(), mockId, session, resource.path("name").asText(), recordId, from, to,
        emits, MAPPER.valueToTree(scenarioNames).toString(), OffsetDateTime.now(clock));
    if (emits != null) {
      emit(mockId, session, resource, recordId, emits, scenarioNames);
    }
    scheduleFrom(mockId, session, resource, recordId, to, scenarioNames);
  }

  /** move_to_state effects of scenarios in force: the record is moved at once, as if its change had happened. */
  public void applyMoveEffects(CompiledMock mock, UUID mockId, String session, JsonNode resource, String recordId, List<String> scenarioNames) {
    for (ScenarioService.Effect e : scenarios.fireResourceEffects(mock, resource.path("id").asText(), scenarioNames, session, Set.of("move_to_state"))) {
      String to = e.effect().path("params").path("state").asText();
      Optional<RecordStore.Rec> rec = records.find(mockId, session, resource.path("id").asText(), recordId, true);
      if (rec.isPresent() && !to.equals(rec.get().state())) {
        JsonNode change = null;
        for (JsonNode c : resource.path("stateChanges")) {
          if (c.path("from").asText().equals(rec.get().state()) && c.path("to").asText().equals(to)) {
            change = c;
          }
        }
        jdbc.update("UPDATE mock_pending_changes SET status = 'SKIPPED', completed_at = now() WHERE mock_id = ? AND session_key = ? AND record_id = ? AND status = 'PENDING'",
            mockId, session, recordId);
        moveTo(mockId, session, resource, recordId, rec.get().state(), to,
            change != null && change.hasNonNull("emits") ? change.get("emits").asText() : null, List.of(e.scenarioSlug()));
      }
    }
  }

  /** Applies the changes triggered by a call to the endpoint, for a record that is in their from state. */
  public void fireCallTriggers(UUID mockId, String session, JsonNode resource, RecordStore.Rec rec, String endpointId, List<String> scenarioNames) {
    String state = rec.state();
    for (JsonNode c : resource.path("stateChanges")) {
      JsonNode t = c.path("trigger");
      if ("call".equals(t.path("type").asText()) && endpointId.equals(t.path("endpointId").asText()) && c.path("from").asText().equals(state)) {
        moveTo(mockId, session, resource, rec.id(), state, c.path("to").asText(), c.hasNonNull("emits") ? c.get("emits").asText() : null, scenarioNames);
        return;
      }
    }
  }

  /** Writes an event for a record to the outbox. At-least-once delivery happens from there (webhooks). */
  public void emit(UUID mockId, String session, JsonNode resource, String recordId, String eventType) {
    emit(mockId, session, resource, recordId, eventType, List.of());
  }

  public void emit(UUID mockId, String session, JsonNode resource, String recordId, String eventType, List<String> scenarioNames) {
    String resourceId = resource.path("id").asText();
    Optional<RecordStore.Rec> rec = records.find(mockId, session, resourceId, recordId, false);
    if (rec.isEmpty()) {
      return;
    }
    // webhook_* effects of scenarios in force decide how this event is delivered
    int duplicates = 0;
    boolean early = false;
    boolean dropped = false;
    List<String> applied = new java.util.ArrayList<>();
    var snap = snapshots.head(mockId).map(snapshots::current);
    if (snap.isPresent()) {
      for (ScenarioService.Effect e : scenarios.fireResourceEffects(snap.get(), resourceId, scenarioNames, session,
          Set.of("webhook_duplicate", "webhook_early", "webhook_drop"))) {
        switch (e.kind()) {
          case "webhook_duplicate" -> duplicates = 1;
          case "webhook_early" -> early = true;
          case "webhook_drop" -> dropped = true;
          default -> { }
        }
        applied.add(e.scenarioSlug());
      }
    }
    String eventId = "evt_" + UUID.randomUUID().toString().replace("-", "");
    ObjectNode payload = MAPPER.createObjectNode();
    payload.put("id", eventId);
    payload.put("type", eventType);
    payload.put("createdAt", OffsetDateTime.now(clock).toString());
    ObjectNode data = payload.putObject("data");
    data.put("resource", resource.path("name").asText());
    data.set("record", rec.get().view());
    jdbc.update("INSERT INTO mock_events (id, mock_id, session_key, resource_id, record_id, event_id, event_type, payload, callback_url, occurred_at, "
            + "duplicates, early, dropped, scenarios) VALUES (?, ?, ?, ?::uuid, ?, ?, ?, ?::jsonb, ?, ?, ?, ?, ?, ?::jsonb)", UUID.randomUUID(), mockId, session, resourceId, recordId,
        eventId, eventType, payload.toString(), rec.get().callbackUrl(), OffsetDateTime.now(clock), duplicates, early, dropped,
        MAPPER.valueToTree(applied).toString());
  }

  private record Due(UUID id, UUID mockId, String session, String resourceId, String recordId, String expected, String target, String emits,
      List<String> scenarios) {}

  /** Claims and applies up to {@code limit} due changes; returns how many were claimed. */
  public int runDue(int limit) {
    Integer n = tx.execute(status -> {
      OffsetDateTime now = OffsetDateTime.now(clock);
      List<Due> due = jdbc.query("SELECT id, mock_id, session_key, resource_id, record_id, expected_state, target_state, emits, scenarios::text "
              + "FROM mock_pending_changes WHERE status = 'PENDING' AND due_at <= ? ORDER BY due_at, id "
              + "FOR UPDATE SKIP LOCKED LIMIT ?",
          (rs, i) -> new Due(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3), rs.getObject(4, UUID.class).toString(),
              rs.getString(5), rs.getString(6), rs.getString(7), rs.getString(8), names(rs.getString(9))), now, limit);
      for (Due d : due) {
        boolean applied = apply(d);
        jdbc.update("UPDATE mock_pending_changes SET status = ?, completed_at = ? WHERE id = ?",
            applied ? "DONE" : "SKIPPED", OffsetDateTime.now(clock), d.id());
      }
      return due.size();
    });
    return n == null ? 0 : n;
  }

  @SuppressWarnings("unchecked")
  private static List<String> names(String json) {
    try {
      return MAPPER.readValue(json, List.class);
    } catch (java.io.IOException e) {
      return List.of();
    }
  }

  private boolean apply(Due d) {
    try {
      var head = snapshots.head(d.mockId());
      if (head.isEmpty()) {
        return false;
      }
      JsonNode resource = snapshots.current(head.get()).resources().get(d.resourceId());
      if (resource == null) {
        return false;
      }
      Optional<RecordStore.Rec> rec = records.find(d.mockId(), d.session(), d.resourceId(), d.recordId(), true);
      if (rec.isEmpty() || !d.expected().equals(rec.get().state())) {
        return false;
      }
      moveTo(d.mockId(), d.session(), resource, d.recordId(), d.expected(), d.target(), d.emits(), d.scenarios());
      return true;
    } catch (RuntimeException e) {
      log.error("state change {} failed", d.id(), e);
      return false;
    }
  }
}
