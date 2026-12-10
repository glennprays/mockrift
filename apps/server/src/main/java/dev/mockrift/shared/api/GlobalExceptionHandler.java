package dev.mockrift.shared.api;

import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/** Renders all management-API errors in the canonical {"error":{...}} shape. */
@RestControllerAdvice
public class GlobalExceptionHandler {

  @ExceptionHandler(ApiException.class)
  public ResponseEntity<Map<String, ApiError>> handleApi(ApiException e) {
    return ResponseEntity.status(e.status()).body(Map.of("error",
        new ApiError(e.code(), e.getMessage(), java.util.UUID.randomUUID().toString(), e.details())));
  }

  @ExceptionHandler(dev.mockrift.sandboxes.service.SandboxService.ValidationException.class)
  public ResponseEntity<Map<String, ApiError>> handleValidation(
      dev.mockrift.sandboxes.service.SandboxService.ValidationException e) {
    return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
        .body(Map.of("error", new ApiError("VALIDATION_ERROR", "definition failed validation",
            java.util.UUID.randomUUID().toString(), List.copyOf(e.errors))));
  }
  @ExceptionHandler(dev.mockrift.sandboxes.importing.ImportException.class)
  public ResponseEntity<Map<String, ApiError>> handleImport(dev.mockrift.sandboxes.importing.ImportException e) {
    return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
        .body(Map.of("error", ApiError.of(e.code(), e.getMessage())));
  }

  @ExceptionHandler(dev.mockrift.ai.AiProviderException.class)
  public ResponseEntity<Map<String, ApiError>> handleAiProvider(dev.mockrift.ai.AiProviderException e) {
    return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
        .body(Map.of("error", ApiError.of(e.code(), e.getMessage())));
  }

  @ExceptionHandler(NoResourceFoundException.class)
  public ResponseEntity<Map<String, ApiError>> handleNoResource(NoResourceFoundException e) {
    return ResponseEntity.status(HttpStatus.NOT_FOUND)
        .body(Map.of("error", ApiError.of("NOT_FOUND", "no such resource: " + e.getResourcePath())));
  }

  @ExceptionHandler(MethodArgumentTypeMismatchException.class)
  public ResponseEntity<Map<String, ApiError>> handleTypeMismatch(MethodArgumentTypeMismatchException e) {
    return ResponseEntity.badRequest()
        .body(Map.of("error", ApiError.of("BAD_REQUEST", "invalid parameter: " + e.getName())));
  }

  /** @Valid body violations -> canonical 400, not the generic 500 fallback. */
  @ExceptionHandler(org.springframework.web.bind.MethodArgumentNotValidException.class)
  public ResponseEntity<Map<String, ApiError>> handleBodyValidation(org.springframework.web.bind.MethodArgumentNotValidException e) {
    String detail = e.getBindingResult().getFieldErrors().stream()
        .map(f -> f.getField() + ": " + f.getDefaultMessage())
        .sorted()
        .findFirst()
        .orElse("invalid request body");
    return ResponseEntity.badRequest()
        .body(Map.of("error", ApiError.of("BAD_REQUEST", detail)));
  }

  /** @RequestParam/@PathVariable constraint violations -> canonical 400. */
  @ExceptionHandler(org.springframework.web.method.annotation.HandlerMethodValidationException.class)
  public ResponseEntity<Map<String, ApiError>> handleMethodValidation(org.springframework.web.method.annotation.HandlerMethodValidationException e) {
    return ResponseEntity.badRequest()
        .body(Map.of("error", ApiError.of("BAD_REQUEST", "invalid request parameter")));
  }

  /** Unreadable bodies: 413 when the size-cap stream aborted the read, else 400 (was the generic 500). */
  @ExceptionHandler(org.springframework.http.converter.HttpMessageNotReadableException.class)
  public ResponseEntity<Map<String, ApiError>> handleUnreadable(
      org.springframework.http.converter.HttpMessageNotReadableException e) {
    for (Throwable t = e; t != null; t = t.getCause()) {
      if (t instanceof PayloadTooLargeException) {
        return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE)
            .body(Map.of("error", ApiError.of("PAYLOAD_TOO_LARGE", t.getMessage())));
      }
    }
    return ResponseEntity.badRequest()
        .body(Map.of("error", ApiError.of("BAD_REQUEST", "unreadable request body")));
  }

  @ExceptionHandler(Exception.class)
  public ResponseEntity<Map<String, ApiError>> handleUnhandled(Exception e) {
    org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(GlobalExceptionHandler.class);
    log.error("unhandled management-API error", e);
    return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
        .body(Map.of("error", ApiError.of("INTERNAL", "unexpected server error")));
  }
}
