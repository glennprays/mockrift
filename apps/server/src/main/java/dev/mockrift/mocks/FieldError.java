package dev.mockrift.mocks;

/** A validation problem addressed to a UI field (for example {@code responses[1].status}), never a schema path. */
public record FieldError(String field, String message) {}
