package dev.seroni.validation;

import dev.seroni.http.HttpException;
import java.util.Map;

/// The input is invalid: status 422 with every message by field. The default exception
/// handler renders it as Laravel does: `{"message": "...", "errors": {...}}` for JSON clients.
///
/// The message is the first error, plus ` (and N more error)` / ` (and N more errors)` when
/// there are more.
public final class ValidationException extends HttpException {

  private static final long serialVersionUID = 1L;

  private final transient ValidationErrors errors;
  private final String errorBag;

  /// A failure with these messages; there must be at least one.
  public ValidationException(ValidationErrors errors) {
    this(errors, "default");
  }

  /// A failure with these messages targeting a named error bag.
  public ValidationException(ValidationErrors errors, String errorBag) {
    super(422, summary(errors));
    if (errors.isEmpty()) {
      throw new IllegalArgumentException("a validation failure needs at least one message");
    }
    this.errors = errors;
    this.errorBag = errorBag.isEmpty() ? "default" : errorBag;
  }

  /// Returns a copy of this exception targeting the named error bag.
  public ValidationException withErrorBag(String bag) {
    return new ValidationException(errors, bag);
  }

  /// The error bag name (`"default"` unless customized).
  public String errorBag() {
    return errorBag;
  }

  /// A failure raised by a handler: `withMessages(Map.of("email", "That address is banned."))`.
  /// The messages are used as written.
  public static ValidationException withMessages(Map<String, String> messages) {
    ValidationErrors errors = new ValidationErrors();
    messages.forEach(errors::add);
    return new ValidationException(errors);
  }

  /// A failure of one field, with its message as written.
  public static ValidationException withMessages(String field, String message) {
    ValidationErrors errors = new ValidationErrors();
    errors.add(field, message);
    return new ValidationException(errors);
  }

  /// The messages by field.
  public ValidationErrors errors() {
    return errors;
  }

  private static String summary(ValidationErrors errors) {
    String first = errors.first();
    if (first == null) {
      return "The given data was invalid.";
    }
    int more = errors.count() - 1;
    if (more == 0) {
      return first;
    }
    return first + " (and " + more + " more error" + (more > 1 ? "s" : "") + ")";
  }
}
