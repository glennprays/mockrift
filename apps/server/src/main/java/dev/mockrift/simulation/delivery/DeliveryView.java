package dev.mockrift.simulation.delivery;

import java.time.OffsetDateTime;

/** One callback event with the state of its delivery job and its most recent attempt. */
public record DeliveryView(String eventId, String eventType, String webhook, String entityType, String entityKey,
    String url, String status, int attempts, int maxAttempts, OffsetDateTime occurredAt, OffsetDateTime dueAt,
    String lastErrorCode, String lastOutcome, Integer lastResponseCode,
    int duplicates, int duplicatesSent) {}
