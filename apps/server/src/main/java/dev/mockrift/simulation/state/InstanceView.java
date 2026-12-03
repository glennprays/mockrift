package dev.mockrift.simulation.state;

/** An instance with its pending transition; next is null when none is pending. */
public record InstanceView(SimulationInstance instance, NextTransition next) {}
