package dev.mockrift.simulation.state;

import java.util.UUID;

/**
 * A PENDING transition whose due time has passed, row-locked by the claiming
 * transaction. Carries the owning instance's identity so the worker can build
 * the callback payload without another read; emit is null for plain transitions.
 */
public record DueTransition(UUID id, UUID instanceId, int seq, String expectedState, String targetState,
    UUID runId, String entityType, String entityKey, TransitionEmit emit) {}
