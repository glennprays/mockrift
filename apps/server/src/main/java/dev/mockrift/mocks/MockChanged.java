package dev.mockrift.mocks;

import java.util.UUID;

/** Published after a revision commits; the SSE channel and caches listen. */
public record MockChanged(UUID mockId, int revision) {}
