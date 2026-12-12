package io.belac.larajava.process;

/// Thrown when an external process cannot be started (for example, binary not found).
public final class ProcessStartException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  public ProcessStartException(String message, Throwable cause) {
    super(message, cause);
  }

  public ProcessStartException(String message) {
    super(message);
  }
}
