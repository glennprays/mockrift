package dev.mockrift.simulation.delivery;

import java.net.ConnectException;

/** The connect-time policy refused a destination; never retried (ADR-0008). */
public class BlockedDestinationException extends ConnectException {
  public BlockedDestinationException(String message) {
    super(message);
  }
}
