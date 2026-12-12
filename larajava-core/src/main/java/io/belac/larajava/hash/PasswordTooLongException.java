package io.belac.larajava.hash;

import io.belac.larajava.http.HttpException;

/// Thrown when a password exceeds bcrypt's 72-byte UTF-8 limit.
public final class PasswordTooLongException extends HttpException {

  private static final long serialVersionUID = 1L;

  public PasswordTooLongException() {
    super(422, "The password field must not be greater than 72 bytes.");
  }
}
