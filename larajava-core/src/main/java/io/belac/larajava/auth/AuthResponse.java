package io.belac.larajava.auth;

import io.belac.larajava.ValueBased;
import io.belac.larajava.http.HttpException;
import io.belac.larajava.validation.Authorization;

/// The decision returned by an [Ability] or [GuestAbility]: allowed, or denied with an HTTP status
/// and message (default 403 `"This action is unauthorized."`, or 404 via [#denyAsNotFound()]).
@ValueBased
public record AuthResponse(boolean allowed, int status, String message) {

  private static final AuthResponse ALLOWED = new AuthResponse(true, 200, "");
  private static final AuthResponse DENIED =
      new AuthResponse(false, 403, "This action is unauthorized.");
  private static final AuthResponse NOT_FOUND = new AuthResponse(false, 404, "Not Found");

  public static AuthResponse allow() {
    return ALLOWED;
  }

  public static AuthResponse allow(boolean condition) {
    return condition ? ALLOWED : DENIED;
  }

  public static AuthResponse deny() {
    return DENIED;
  }

  public static AuthResponse deny(String message) {
    return new AuthResponse(false, 403, message);
  }

  /// Denies with 404 Not Found so unauthorized callers cannot tell whether a resource exists.
  public static AuthResponse denyAsNotFound() {
    return NOT_FOUND;
  }

  public static AuthResponse denyWithStatus(int status) {
    String msg = switch (status) {
      case 401 -> "Unauthenticated.";
      case 403 -> "This action is unauthorized.";
      case 404 -> "Not Found";
      default -> "Forbidden";
    };
    return new AuthResponse(false, status, msg);
  }

  public static AuthResponse denyWithStatus(int status, String message) {
    return new AuthResponse(false, status, message);
  }

  /// Throws an [HttpException] if this decision is a denial.
  public void ensureAllowed() {
    if (!allowed) {
      throw new HttpException(status, message);
    }
  }

  /// Converts this policy decision into a form-request [Authorization].
  public Authorization toValidationAuthorization() {
    return allowed ? Authorization.allow() : Authorization.deny(message);
  }
}
