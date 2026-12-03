package dev.mockrift.simulation.state;

import java.time.OffsetDateTime;

/** The PENDING transition of an instance: the state it moves to and when. */
public record NextTransition(String targetState, OffsetDateTime dueAt) {}
