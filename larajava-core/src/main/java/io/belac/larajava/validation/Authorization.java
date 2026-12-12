package io.belac.larajava.validation;

import io.belac.larajava.ValueBased;

/// The answer of [FormRequest#authorize()]. A denial answers 403 with its message.
///
/// @param allowed whether the caller may go on
/// @param message the 403 message when not allowed
@ValueBased
public record Authorization(boolean allowed, String message) {

  /// Laravel's 403 message.
  public static final String UNAUTHORIZED = "This action is unauthorized.";

  private static final Authorization ALLOWED = new Authorization(true, "");
  private static final Authorization DENIED = new Authorization(false, UNAUTHORIZED);

  /// Anyone may send this input.
  public static Authorization allow() {
    return ALLOWED;
  }

  /// Allowed when `condition` holds, otherwise 403 `This action is unauthorized.`.
  public static Authorization allow(boolean condition) {
    return condition ? ALLOWED : DENIED;
  }

  /// Denied, with the message shown to the client.
  public static Authorization deny(String message) {
    return new Authorization(false, message);
  }

  /// Denied with Laravel's message.
  public static Authorization deny() {
    return DENIED;
  }
}
