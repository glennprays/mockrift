package dev.mockrift.shared.api;

import java.io.IOException;

/** A request body exceeded the configured management-API size cap while being read. */
public class PayloadTooLargeException extends IOException {

  public PayloadTooLargeException(long maxBytes) {
    super("request body exceeds " + maxBytes + " bytes");
  }
}
