package dev.mockrift.simulation.state;

/** Callback a transition emits when it commits; the URL and retry policy are copied from the revision (ADR-0008). */
public record TransitionEmit(String webhook, String eventType, String url, int maxAttempts, int initialDelayMs,
    int maxDelayMs, int timeoutMs, int duplicates) {}
