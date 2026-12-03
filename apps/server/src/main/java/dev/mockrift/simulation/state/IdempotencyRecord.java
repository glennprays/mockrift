package dev.mockrift.simulation.state;

import java.time.OffsetDateTime;
import java.util.UUID;

/** One claimed Idempotency-Key; the response columns are null while the first request is in flight. */
public record IdempotencyRecord(
    UUID id, UUID instanceId, String requestHash, Integer responseStatus, String responseHeaders,
    byte[] responseBody, OffsetDateTime expiresAt) {}
