package dev.mockrift.simulation.state;

/** One step of an entity's transition chain, compiled from the published definition. */
public record TransitionStep(String from, String to, long afterMs, TransitionEmit emit) {}
