package dev.mockrift.shared.api;

import java.util.List;

/** Canonical management-API error body: {"error":{"code","message","requestId","details":[]}}. */
public record ApiError(String code, String message, String requestId, List<Object> details) {

  public static ApiError of(String code, String message) {
    return new ApiError(code, message, java.util.UUID.randomUUID().toString(), List.of());
  }
}
