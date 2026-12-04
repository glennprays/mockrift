package dev.mockrift.simulation.service;

import java.util.UUID;

/** Published after a revision publish or sandbox archive commits. */
public record ServingEvent(UUID sandboxId, Type type, boolean keepState) {

  public ServingEvent(UUID sandboxId, Type type) {
    this(sandboxId, type, false);
  }

  public enum Type { PUBLISH, ARCHIVE }
}
