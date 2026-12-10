package dev.mockrift.mocks;

import java.util.UUID;

/** A scenario was turned on or off for everyone, or expired. */
public record ScenarioChanged(UUID mockId) {}
