package dev.mockrift.simulation.delivery;

/** What one callback attempt did. errorCode is null on success. */
public record SendResult(Kind kind, Integer httpStatus, String errorCode) {

  /** SUCCESS: 2xx. RETRYABLE: try again later. TERMINAL and BLOCKED: never retried. */
  public enum Kind { SUCCESS, RETRYABLE, TERMINAL, BLOCKED }

  public static SendResult success(int status) {
    return new SendResult(Kind.SUCCESS, status, null);
  }

  /** Classifies an HTTP status: 408, 425, 429 and 5xx retry; any other non-2xx is terminal. */
  public static SendResult forStatus(int status) {
    if (status >= 200 && status < 300) {
      return success(status);
    }
    boolean retry = status == 408 || status == 425 || status == 429 || status >= 500;
    return new SendResult(retry ? Kind.RETRYABLE : Kind.TERMINAL, status,
        status >= 300 && status < 400 ? "REDIRECT_NOT_FOLLOWED" : "HTTP_" + status);
  }
}
