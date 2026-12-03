package dev.mockrift.simulation.state;

import java.util.UUID;

/** A PENDING transition whose due time has passed, row-locked by the claiming transaction. */
public record DueTransition(UUID id, UUID instanceId, int seq, String expectedState, String targetState) {}
