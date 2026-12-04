package dev.mockrift.simulation.faults;

import dev.mockrift.activity.ActivityService;
import dev.mockrift.sandboxes.domain.SandboxRevision;
import dev.mockrift.sandboxes.domain.SandboxRevisionRepository;
import dev.mockrift.sandboxes.service.SandboxService;
import dev.mockrift.shared.api.ApiException;
import dev.mockrift.shared.security.ActorContext;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.SplittableRandom;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Runtime fault switches (ADR-0013). Resolved on every matching request and by the delivery worker from a bounded
 * cache whose entries live at most {@code mockrift.faults.cache-ttl} (500 ms), so a change made on one JVM is seen by
 * the others within one second. Counters are run-scoped and atomic in PostgreSQL, so "every 3rd call" is
 * deterministic and survives restarts. Toggling never publishes and never resets state.
 */
@Service
public class FaultSwitchService {

  /** What the listener should do to one call, chosen from the switches that fired. */
  public record Decision(FaultSwitch.Kind kind, Integer statusCode, Integer delayMs, UUID switchId) {}

  /** The fixed presets (ADR-0013). Their exact rules are shown in the confirmation before they apply. */
  public record PresetRule(String label, FaultSwitch.Kind kind, FaultSwitch.RuleType rule, int n, Integer status,
      Integer delayMs) {}

  public static final Map<String, List<PresetRule>> PRESETS = Map.of(
      "flaky_provider", List.of(
          new PresetRule("Server error on 20% of calls", FaultSwitch.Kind.STATUS, FaultSwitch.RuleType.PERCENT, 20, 503, null),
          new PresetRule("Every 5th call times out", FaultSwitch.Kind.TIMEOUT, FaultSwitch.RuleType.EVERY_NTH, 5, null, 30_000),
          new PresetRule("Every webhook is delivered twice", FaultSwitch.Kind.DUPLICATE, FaultSwitch.RuleType.EVERY_NTH, 1, null, null)),
      "full_outage", List.of(
          new PresetRule("Every call returns 503", FaultSwitch.Kind.STATUS, FaultSwitch.RuleType.EVERY_NTH, 1, 503, null),
          new PresetRule("No webhook is delivered", FaultSwitch.Kind.SUPPRESS_DELIVERY, FaultSwitch.RuleType.EVERY_NTH, 1, null, null)),
      "slow_day", List.of(
          new PresetRule("Every call takes 2 s longer", FaultSwitch.Kind.DELAY, FaultSwitch.RuleType.EVERY_NTH, 1, null, 2000)));

  public static final int MAX_SWITCHES_PER_MOCK = 50;
  private static final int MAX_CACHED_SANDBOXES = 500;

  private record Cached(List<FaultSwitch> switches, long loadedAtMillis) {}

  private final FaultSwitchRepository repository;
  private final SandboxService sandboxes;
  private final SandboxRevisionRepository revisions;
  private final ActivityService activity;
  private final TransactionTemplate tx;
  private final Clock clock;
  private final long ttlMillis;
  private final ConcurrentHashMap<UUID, Cached> cache = new ConcurrentHashMap<>();

  public FaultSwitchService(FaultSwitchRepository repository, SandboxService sandboxes, SandboxRevisionRepository revisions,
      ActivityService activity, TransactionTemplate tx, Clock clock,
      @Value("${mockrift.faults.cache-ttl:500ms}") Duration ttl) {
    this.revisions = revisions;
    if (ttl.toMillis() > 500) {
      throw new IllegalStateException("mockrift.faults.cache-ttl must be at most 500ms so a change is seen within one second");
    }
    this.repository = repository;
    this.sandboxes = sandboxes;
    this.activity = activity;
    this.tx = tx;
    this.clock = clock;
    this.ttlMillis = ttl.toMillis();
  }

  // ---- decisions (hot path) ----

  /** Switches stored as on for the mock, served from the bounded cache. */
  List<FaultSwitch> onSwitches(UUID sandboxId) {
    long now = System.currentTimeMillis();
    Cached hit = cache.get(sandboxId);
    if (hit != null && now - hit.loadedAtMillis() <= ttlMillis) {
      return hit.switches();
    }
    List<FaultSwitch> fresh = repository.onForSandbox(sandboxId);
    if (cache.size() >= MAX_CACHED_SANDBOXES) {
      cache.entrySet().removeIf(e -> now - e.getValue().loadedAtMillis() > ttlMillis);
      if (cache.size() >= MAX_CACHED_SANDBOXES) {
        return fresh; // still bounded: serve uncached rather than grow
      }
    }
    cache.put(sandboxId, new Cached(fresh, now));
    return fresh;
  }

  private void invalidate(UUID sandboxId) {
    cache.remove(sandboxId);
  }

  /**
   * The fault to apply to one HTTP call, or empty. Every on switch that covers the endpoint consumes one counter tick;
   * when several fire, the most disruptive wins (reset, timeout, status, delay) and ties go to the earliest created.
   */
  public Optional<Decision> decideHttp(UUID sandboxId, String endpointRef, UUID runId, long runSeed) {
    OffsetDateTime now = OffsetDateTime.now(clock);
    Decision best = null;
    int bestSeverity = -1;
    for (FaultSwitch s : onSwitches(sandboxId)) {
      if (!s.kind().httpKind() || !s.effectivelyOn(now) || !s.appliesTo(endpointRef)) {
        continue;
      }
      if (fires(s, runId, runSeed)) {
        repository.recordFired(s.id(), runId);
        if (s.kind().severity() > bestSeverity) {
          bestSeverity = s.kind().severity();
          best = new Decision(s.kind(), s.statusCode(), s.delayMs(), s.id());
        }
      }
    }
    return Optional.ofNullable(best);
  }

  /** Whether a switch of the given webhook-side kind fires for one event. Consumes a counter tick. */
  public boolean fireWebhookSide(UUID sandboxId, FaultSwitch.Kind kind, UUID runId, long runSeed) {
    OffsetDateTime now = OffsetDateTime.now(clock);
    boolean fired = false;
    for (FaultSwitch s : onSwitches(sandboxId)) {
      if (s.kind() == kind && s.effectivelyOn(now) && fires(s, runId, runSeed)) {
        repository.recordFired(s.id(), runId);
        fired = true;
      }
    }
    return fired;
  }

  /** True when an on, non-expired switch of this kind exists (no counter tick). Used to decide enqueue-before-response. */
  public boolean isArmed(UUID sandboxId, String endpointRef, FaultSwitch.Kind kind) {
    OffsetDateTime now = OffsetDateTime.now(clock);
    return onSwitches(sandboxId).stream()
        .anyMatch(s -> s.kind() == kind && s.effectivelyOn(now) && s.appliesTo(endpointRef));
  }

  private boolean fires(FaultSwitch s, UUID runId, long runSeed) {
    long index = repository.nextIndex(s.id(), runId);
    return switch (s.rule().type()) {
      case EVERY_NTH -> (index + 1) % s.rule().n() == 0;
      case NEXT_N -> index < s.rule().n();
      case PERCENT -> new SplittableRandom(runSeed ^ (s.id().getLeastSignificantBits() * 0x9E3779B97F4A7C15L) ^ index)
          .nextInt(100) < s.rule().n();
    };
  }

  // ---- management ----

  public record Spec(String endpointRef, String kind, String rule, Integer n, Integer statusCode, Integer delayMs,
      Integer autoOffMinutes) {}

  public List<FaultSwitch> list(UUID sandboxId) {
    sandboxes.get(sandboxId);
    return repository.forSandbox(sandboxId);
  }

  public List<FaultSwitch> listAll() {
    return repository.all();
  }

  public FaultSwitch create(UUID sandboxId, Spec spec) {
    sandboxes.requireSandboxActive(sandboxId);
    FaultSwitch.Kind kind;
    FaultSwitch.RuleType rule;
    try {
      kind = FaultSwitch.Kind.parse(spec.kind());
      rule = FaultSwitch.RuleType.parse(spec.rule());
    } catch (IllegalArgumentException e) {
      throw ApiException.badRequest("BAD_REQUEST", e.getMessage());
    }
    int n = spec.n() == null ? 1 : spec.n();
    validate(kind, rule, n, spec.statusCode(), spec.delayMs());
    if (repository.forSandbox(sandboxId).size() >= MAX_SWITCHES_PER_MOCK) {
      throw ApiException.conflict("TOO_MANY_FAULTS", "a mock can have at most " + MAX_SWITCHES_PER_MOCK + " fault switches");
    }
    String endpoint = spec.endpointRef() == null || spec.endpointRef().isBlank() ? null : spec.endpointRef().trim();
    if (endpoint != null && !kind.httpKind() && kind != FaultSwitch.Kind.WEBHOOK_BEFORE_RESPONSE) {
      throw ApiException.badRequest("BAD_REQUEST", kind.wire() + " applies to webhooks, not to one endpoint");
    }
    if (kind == FaultSwitch.Kind.WEBHOOK_BEFORE_RESPONSE) {
      requireImmediateEmit(sandboxId, endpoint);
    }
    OffsetDateTime now = OffsetDateTime.now(clock);
    String who = ActorContext.current().name();
    FaultSwitch created = new FaultSwitch(UUID.randomUUID(), sandboxId, endpoint, kind,
        new FaultSwitch.Rule(rule, n), kind == FaultSwitch.Kind.STATUS ? (spec.statusCode() == null ? 503 : spec.statusCode()) : null,
        kind == FaultSwitch.Kind.DELAY || kind == FaultSwitch.Kind.TIMEOUT ? delayFor(kind, spec.delayMs()) : null,
        null, false, null, null, null, who, now);
    tx.executeWithoutResult(status -> {
      repository.insert(created);
      activity.record("fault.create", sandboxId, Map.of("fault", describe(created)));
    });
    invalidate(sandboxId);
    return created;
  }

  /** Switches a fault on or off. Never publishes, never resets state. */
  public FaultSwitch setOn(UUID id, boolean on, Integer autoOffMinutes) {
    FaultSwitch current = repository.find(id).orElseThrow(() -> ApiException.notFound("fault " + id + " not found"));
    if (autoOffMinutes != null && (autoOffMinutes < 1 || autoOffMinutes > 7 * 24 * 60)) {
      throw ApiException.badRequest("BAD_REQUEST", "autoOffMinutes must be between 1 and 10080");
    }
    OffsetDateTime now = OffsetDateTime.now(clock);
    OffsetDateTime autoOff = on && autoOffMinutes != null ? now.plusMinutes(autoOffMinutes) : null;
    if (on && current.kind() == FaultSwitch.Kind.WEBHOOK_BEFORE_RESPONSE) {
      requireImmediateEmit(current.sandboxId(), current.endpointRef());
    }
    tx.executeWithoutResult(status -> {
      repository.setOn(id, on, ActorContext.current().name(), now, autoOff);
      java.util.Map<String, Object> details = new java.util.LinkedHashMap<>();
      details.put("fault", describe(current));
      details.put("on", on);
      if (autoOff != null) {
        details.put("autoOffAt", autoOff.toString());
      }
      activity.record(on ? "fault.on" : "fault.off", current.sandboxId(), details);
    });
    invalidate(current.sandboxId());
    return repository.find(id).orElseThrow();
  }

  public void delete(UUID id) {
    FaultSwitch current = repository.find(id).orElseThrow(() -> ApiException.notFound("fault " + id + " not found"));
    tx.executeWithoutResult(status -> {
      repository.delete(id);
      activity.record("fault.delete", current.sandboxId(), Map.of("fault", describe(current)));
    });
    invalidate(current.sandboxId());
  }

  /** The exact rules of a preset, for the confirmation shown before applying it. */
  public List<PresetRule> presetRules(String preset) {
    List<PresetRule> rules = PRESETS.get(preset);
    if (rules == null) {
      throw ApiException.badRequest("BAD_REQUEST", "preset must be flaky_provider, full_outage, slow_day or all_off");
    }
    return rules;
  }

  /** Replaces any earlier copy of the preset and switches its faults on; "all_off" switches everything off. */
  public List<FaultSwitch> applyPreset(UUID sandboxId, String preset) {
    sandboxes.requireSandboxActive(sandboxId);
    OffsetDateTime now = OffsetDateTime.now(clock);
    String who = ActorContext.current().name();
    if ("all_off".equals(preset)) {
      int off = tx.execute(status -> {
        int n = repository.setAllOff(sandboxId, who, now);
        activity.record("fault.preset", sandboxId, Map.of("preset", "all_off", "switchedOff", n));
        return n;
      });
      invalidate(sandboxId);
      return repository.forSandbox(sandboxId);
    }
    List<PresetRule> rules = presetRules(preset);
    List<FaultSwitch> created = new ArrayList<>();
    tx.executeWithoutResult(status -> {
      repository.deletePreset(sandboxId, preset);
      for (PresetRule r : rules) {
        FaultSwitch s = new FaultSwitch(UUID.randomUUID(), sandboxId, null, r.kind(),
            new FaultSwitch.Rule(r.rule(), r.n()), r.status(), r.delayMs(), preset, true, who, now, null, who, now);
        repository.insert(s);
        created.add(s);
      }
      activity.record("fault.preset", sandboxId, Map.of("preset", preset, "faults", rules.size()));
    });
    invalidate(sandboxId);
    return created;
  }

  public Map<UUID, long[]> counters(UUID runId) {
    return repository.counters(runId);
  }

  /**
   * Webhook-before-response only makes sense for a create call whose first transition has no delay and emits a
   * webhook. Enabling it for anything else is refused with the reason, instead of silently doing nothing.
   */
  private void requireImmediateEmit(UUID sandboxId, String endpointRef) {
    SandboxRevision live = revisions.findBySandboxIdOrderByRevisionDesc(sandboxId).stream()
        .filter(SandboxRevision::isPublished).findFirst().orElse(null);
    if (live == null) {
      throw ApiException.conflict("FAULT_NOT_APPLICABLE", "publish the mock first: webhook before response needs a live revision");
    }
    boolean ok = false;
    Map<String, Object> def = live.definitionAsMap();
    if (def.get("endpoints") instanceof List<?> endpoints && def.get("entities") instanceof List<?> entities) {
      for (Object e : endpoints) {
        if (!(e instanceof Map<?, ?> ep) || !(ep.get("entity") instanceof Map<?, ?> binding)
            || !"create".equals(binding.get("action"))) {
          continue;
        }
        if (endpointRef != null && !endpointRef.equals(ep.get("id"))) {
          continue;
        }
        for (Object en : entities) {
          if (en instanceof Map<?, ?> entity && String.valueOf(binding.get("type")).equals(entity.get("type"))
              && entity.get("transitions") instanceof List<?> ts) {
            for (Object t : ts) {
              if (t instanceof Map<?, ?> tr && String.valueOf(entity.get("initialState")).equals(tr.get("from"))) {
                ok |= tr.get("emits") != null && tr.get("afterMs") instanceof Number n && n.longValue() == 0;
              }
            }
          }
        }
      }
    }
    if (!ok) {
      throw ApiException.conflict("FAULT_NOT_APPLICABLE", "webhook before response needs a create call whose first state "
          + "change has no delay and sends a webhook; the live revision has none");
    }
  }

  private static Integer delayFor(FaultSwitch.Kind kind, Integer requested) {
    int def = kind == FaultSwitch.Kind.TIMEOUT ? 30_000 : 2000;
    return requested == null ? def : requested;
  }

  private static void validate(FaultSwitch.Kind kind, FaultSwitch.RuleType rule, int n, Integer status, Integer delayMs) {
    if (rule == FaultSwitch.RuleType.PERCENT ? n < 1 || n > 100 : n < 1 || n > 1_000_000) {
      throw ApiException.badRequest("BAD_REQUEST", rule == FaultSwitch.RuleType.PERCENT
          ? "percent must be between 1 and 100" : "n must be between 1 and 1000000");
    }
    if (status != null && (kind != FaultSwitch.Kind.STATUS || status < 400 || status > 599)) {
      throw ApiException.badRequest("BAD_REQUEST", "statusCode applies to error status faults and must be 400 to 599");
    }
    if (delayMs != null && (!(kind == FaultSwitch.Kind.DELAY || kind == FaultSwitch.Kind.TIMEOUT) || delayMs < 0 || delayMs > 60_000)) {
      throw ApiException.badRequest("BAD_REQUEST", "delayMs applies to slow and timeout faults, 0 to 60000");
    }
  }

  /** One plain-language line, used in Activity and in the UI. */
  public static String describe(FaultSwitch s) {
    String what = switch (s.kind()) {
      case STATUS -> "error " + (s.statusCode() == null ? 503 : s.statusCode());
      case DELAY -> "slow response (+" + (s.delayMs() == null ? 2000 : s.delayMs()) + " ms)";
      case TIMEOUT -> "timeout (" + (s.delayMs() == null ? 30_000 : s.delayMs()) + " ms)";
      case RESET -> "connection reset";
      case DUPLICATE -> "duplicate webhook";
      case SUPPRESS_DELIVERY -> "webhook never sent";
      case WEBHOOK_BEFORE_RESPONSE -> "webhook before response";
    };
    String when = switch (s.rule().type()) {
      case EVERY_NTH -> s.rule().n() == 1 ? "every call" : "every " + s.rule().n() + "th call";
      case PERCENT -> s.rule().n() + "% of calls";
      case NEXT_N -> "the next " + s.rule().n() + " calls";
    };
    return what + ", " + when + (s.endpointRef() == null ? "" : " on " + s.endpointRef());
  }
}
