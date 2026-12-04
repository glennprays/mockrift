package dev.mockrift.simulation.faults;

import java.time.OffsetDateTime;
import java.util.UUID;

/** A persisted runtime fault switch. {@code endpointRef} null means every endpoint of the mock. */
public record FaultSwitch(UUID id, UUID sandboxId, String endpointRef, Kind kind, Rule rule, Integer statusCode,
    Integer delayMs, String preset, boolean on, String switchedBy, OffsetDateTime switchedAt,
    OffsetDateTime autoOffAt, String createdBy, OffsetDateTime createdAt) {

  public enum Kind {
    STATUS("status", 3), DELAY("delay", 1), TIMEOUT("timeout", 4), RESET("reset", 5), DUPLICATE("duplicate", 0),
    SUPPRESS_DELIVERY("suppress_delivery", 0), WEBHOOK_BEFORE_RESPONSE("webhook_before_response", 0);

    private final String wire;
    /** Higher wins when several switches fire on the same HTTP call; 0 marks a webhook-side kind. */
    private final int severity;

    Kind(String wire, int severity) {
      this.wire = wire;
      this.severity = severity;
    }

    public String wire() {
      return wire;
    }

    public int severity() {
      return severity;
    }

    public boolean httpKind() {
      return severity > 0;
    }

    public static Kind parse(String wire) {
      for (Kind k : values()) {
        if (k.wire.equals(wire)) {
          return k;
        }
      }
      throw new IllegalArgumentException("unknown fault kind " + wire);
    }
  }

  public enum RuleType {
    EVERY_NTH("every_nth"), PERCENT("percent"), NEXT_N("next_n");

    private final String wire;

    RuleType(String wire) {
      this.wire = wire;
    }

    public String wire() {
      return wire;
    }

    public static RuleType parse(String wire) {
      for (RuleType t : values()) {
        if (t.wire.equals(wire)) {
          return t;
        }
      }
      throw new IllegalArgumentException("unknown fault rule " + wire);
    }
  }

  public record Rule(RuleType type, int n) {}

  /** On, and not past its automatic switch-off time. */
  public boolean effectivelyOn(OffsetDateTime now) {
    return on && (autoOffAt == null || autoOffAt.isAfter(now));
  }

  public boolean appliesTo(String endpoint) {
    return endpointRef == null || endpointRef.equals(endpoint);
  }
}
