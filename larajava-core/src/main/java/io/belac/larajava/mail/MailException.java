package io.belac.larajava.mail;

/// Unchecked exception raised when sending or constructing an email fails.
public final class MailException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  public MailException(String message) {
    super(message);
  }

  public MailException(String message, Throwable cause) {
    super(message, cause);
  }
}
