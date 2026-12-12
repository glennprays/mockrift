package dev.mockrift.mocks;

import com.fasterxml.jackson.databind.JsonNode;
import dev.mockrift.activity.ActivityService;
import dev.mockrift.shared.api.ApiException;
import dev.mockrift.shared.security.ActorContext;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** Scenarios turned on for everyone: who, until when, and the scheduler that turns them off. */
@Service
public class Activations {

  public record Active(UUID id, UUID mockId, String mockName, String mockSlug, String scenarioId, String scenarioName, String slug,
      String by, String since, String until) {}

  private final JdbcTemplate jdbc;
  private final TransactionTemplate tx;
  private final Clock clock;
  private final ActivityService activity;
  private final MockSnapshots snapshots;
  private final ApplicationEventPublisher events;

  public Activations(JdbcTemplate jdbc, TransactionTemplate tx, Clock clock, ActivityService activity, MockSnapshots snapshots,
      ApplicationEventPublisher events) {
    this.jdbc = jdbc;
    this.tx = tx;
    this.clock = clock;
    this.activity = activity;
    this.snapshots = snapshots;
    this.events = events;
  }

  /** Turns a scenario on for everyone until {@code until} (null = until turned off). Turning it on again renews it. */
  public Active turnOn(UUID mockId, String scenarioId, OffsetDateTime until) {
    OffsetDateTime now = OffsetDateTime.now(clock);
    if (until != null && !until.isAfter(now)) {
      throw ApiException.badRequest("BAD_REQUEST", "The end time is already past.");
    }
    if (until != null && until.isAfter(now.plusDays(31))) {
      throw ApiException.badRequest("BAD_REQUEST", "A scenario can be on for 31 days at most. Choose until turned off instead.");
    }
    CompiledMock mock = compiled(mockId);
    JsonNode scenario = mock.scenariosById().get(scenarioId);
    if (scenario == null) {
      throw ApiException.notFound("No such scenario.");
    }
    String by = ActorContext.current().name();
    tx.executeWithoutResult(s -> {
      jdbc.update("UPDATE mock_scenario_activations SET ended_at = ? WHERE mock_id = ? AND scenario_id = ?::uuid AND ended_at IS NULL", now, mockId, scenarioId);
      jdbc.update("INSERT INTO mock_scenario_activations (id, mock_id, scenario_id, by_name, activated_at, until) VALUES (?, ?, ?::uuid, ?, ?, ?)",
          UUID.randomUUID(), mockId, scenarioId, by, now, until);
      activity.record("scenario.on", mockId, Map.of("scenario", scenario.path("name").asText(), "until", until == null ? "until turned off" : until.toString()));
    });
    events.publishEvent(new ScenarioChanged(mockId));
    return list(mockId).stream().filter(a -> a.scenarioId().equals(scenarioId)).findFirst().orElseThrow();
  }

  public void turnOff(UUID mockId, String scenarioId) {
    OffsetDateTime now = OffsetDateTime.now(clock);
    int ended = tx.execute(s -> {
      int n = jdbc.update("UPDATE mock_scenario_activations SET ended_at = ? WHERE mock_id = ? AND scenario_id = ?::uuid AND ended_at IS NULL", now, mockId, scenarioId);
      if (n > 0) {
        activity.record("scenario.off", mockId, Map.of("scenario", scenarioName(mockId, scenarioId)));
      }
      return n;
    });
    if (ended == 0) {
      throw ApiException.notFound("That scenario is not on for everyone.");
    }
    events.publishEvent(new ScenarioChanged(mockId));
  }

  /** Ends activations whose time has passed; returns how many. Safe to run on several instances at once. */
  public int expireDue() {
    OffsetDateTime now = OffsetDateTime.now(clock);
    List<UUID> mocks = tx.execute(s -> jdbc.query("UPDATE mock_scenario_activations SET ended_at = ? WHERE ended_at IS NULL AND until IS NOT NULL AND until <= ? RETURNING mock_id",
        (rs, i) -> rs.getObject(1, UUID.class), now, now));
    if (mocks == null || mocks.isEmpty()) {
      return 0;
    }
    mocks.stream().distinct().forEach(m -> {
      activity.record(dev.mockrift.shared.security.Actor.SYSTEM, null, "scenario.expired", m, Map.of());
      events.publishEvent(new ScenarioChanged(m));
    });
    return mocks.size();
  }

  public List<Active> list(UUID mockId) {
    return query("a.mock_id = ?", mockId);
  }

  /** Every scenario that is on for everyone, across mocks, for the status bar and the Scenarios page. */
  public List<Active> all() {
    return query("TRUE");
  }

  private List<Active> query(String where, Object... args) {
    OffsetDateTime now = OffsetDateTime.now(clock);
    java.util.ArrayList<Object> params = new java.util.ArrayList<>(List.of(args));
    params.add(now);
    return jdbc.query("SELECT a.id, a.mock_id, m.name, m.slug, a.scenario_id, a.by_name, a.activated_at, a.until, "
            + "(SELECT s.body->>'name' FROM mock_items s WHERE s.id = a.scenario_id), (SELECT s.body->>'slug' FROM mock_items s WHERE s.id = a.scenario_id) "
            + "FROM mock_scenario_activations a JOIN mocks m ON m.id = a.mock_id WHERE " + where
            + " AND a.ended_at IS NULL AND (a.until IS NULL OR a.until > ?) ORDER BY a.activated_at, a.id",
        (rs, i) -> new Active(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3), rs.getString(4),
            rs.getObject(5, UUID.class).toString(), rs.getString(9), rs.getString(10), rs.getString(6),
            rs.getObject(7, OffsetDateTime.class).toString(), rs.getObject(8, OffsetDateTime.class) == null ? null : rs.getObject(8, OffsetDateTime.class).toString()),
        params.toArray());
  }

  private String scenarioName(UUID mockId, String scenarioId) {
    return compiled(mockId).scenariosById().containsKey(scenarioId) ? compiled(mockId).scenariosById().get(scenarioId).path("name").asText() : scenarioId;
  }

  private CompiledMock compiled(UUID mockId) {
    return snapshots.current(snapshots.head(mockId).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "No such mock.")));
  }
}
