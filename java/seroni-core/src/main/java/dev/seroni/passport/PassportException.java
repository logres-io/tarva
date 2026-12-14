package dev.seroni.passport;

import dev.seroni.http.HttpException;

/// Thrown when a Passport OAuth2 grant, PKCE verification, refresh token, or bearer token fails.
public final class PassportException extends HttpException {

  private static final long serialVersionUID = 1L;

  public PassportException(String message) {
    super(401, message);
  }

  public PassportException(int status, String message) {
    super(status, message);
  }
}
