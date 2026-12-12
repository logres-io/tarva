package io.belac.larajava.schedule;

/// Thrown when a cron expression cannot be parsed or specifies out-of-range fields.
public final class InvalidCronExpressionException extends IllegalArgumentException {

  private static final long serialVersionUID = 1L;

  public InvalidCronExpressionException(String message) {
    super(message);
  }
}
