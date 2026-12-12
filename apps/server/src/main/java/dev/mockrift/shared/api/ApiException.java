package dev.mockrift.shared.api;

import java.util.Map;
import org.springframework.http.HttpStatus;

/** Thrown by management services; rendered by GlobalExceptionHandler. */
public class ApiException extends RuntimeException {

  private final HttpStatus status;
  private final String code;
  private final java.util.List<Object> details;

  public ApiException(HttpStatus status, String code, String message) {
    this(status, code, message, java.util.List.of());
  }

  public ApiException(HttpStatus status, String code, String message, java.util.List<Object> details) {
    super(message);
    this.status = status;
    this.code = code;
    this.details = details;
  }

  public java.util.List<Object> details() { return details; }

  public HttpStatus status() { return status; }

  public String code() { return code; }

  public static ApiException notFound(String message) {
    return new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", message);
  }

  public static ApiException conflict(String code, String message) {
    return new ApiException(HttpStatus.CONFLICT, code, message);
  }

  public static ApiException badRequest(String code, String message) {
    return new ApiException(HttpStatus.BAD_REQUEST, code, message);
  }

  public static ApiException unprocessable(String code, String message, Map<String, Object> detail) {
    return new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, code, message);
  }
}
