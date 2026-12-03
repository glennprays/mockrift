package dev.mockrift.simulation.state;

import java.time.OffsetDateTime;
import java.util.UUID;

/** One run binds simulation instances to one published revision of a sandbox. */
public record SimulationRun(
    UUID id, UUID sandboxId, UUID revisionId, int revision, String status, int instanceCount, long seed,
    OffsetDateTime startedAt, OffsetDateTime endedAt, UUID resetFrom) {}
