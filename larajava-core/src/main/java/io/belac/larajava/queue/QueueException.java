package io.belac.larajava.queue;

/// Unchecked exception raised when a queue operation or job execution fails.
public class QueueException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  public QueueException(String message) {
    super(message);
  }

  public QueueException(String message, Throwable cause) {
    super(message, cause);
  }
}
