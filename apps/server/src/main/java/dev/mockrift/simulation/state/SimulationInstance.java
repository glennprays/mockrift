package dev.mockrift.simulation.state;

import java.time.OffsetDateTime;
import java.util.UUID;

/** Committed state of one entity instance; version increments on every state change. */
public record SimulationInstance(
    UUID id, UUID runId, String entityType, String entityKey, String state, long version,
    OffsetDateTime createdAt, OffsetDateTime updatedAt) {}
