package dev.mockrift.simulation.delivery;

import java.util.UUID;

/** A delivery job leased by this worker, with what it needs to send and to sign. */
public record DueJob(UUID id, String url, int attempts, int maxAttempts, int initialDelayMs, int maxDelayMs,
    int timeoutMs, String eventId, String payload, UUID sandboxId,
    long seed, int duplicates, int duplicatesSent, UUID runId) {}
