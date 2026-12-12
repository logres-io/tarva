package io.belac.larajava.notification;

/// Unchecked exception raised when delivering a notification fails.
public final class NotificationException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  public NotificationException(String message) {
    super(message);
  }

  public NotificationException(String message, Throwable cause) {
    super(message, cause);
  }
}
