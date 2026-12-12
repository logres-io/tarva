package io.belac.larajava.rate;

import io.belac.larajava.http.Header;
import io.belac.larajava.http.HttpException;
import io.belac.larajava.validation.ValidationErrors;
import io.belac.larajava.validation.ValidationException;
import java.time.Duration;
import java.util.List;

/// Thrown when a rate limit is exceeded. Answers `429 Too Many Requests` with `Retry-After`,
/// `X-RateLimit-Limit` and `X-RateLimit-Remaining: 0`, and can be turned into a field-level
/// [ValidationException] via [#on(String, String)].
public final class TooManyAttemptsException extends HttpException {

  private static final long serialVersionUID = 1L;

  private final int limit;
  private final Duration retryAfter;

  public TooManyAttemptsException(int limit, Duration retryAfter) {
    super(
        429,
        "Too Many Attempts.",
        List.of(
            new Header("Retry-After", Long.toString(ceilSeconds(retryAfter))),
            new Header("X-RateLimit-Limit", Integer.toString(limit)),
            new Header("X-RateLimit-Remaining", "0")));
    this.limit = limit;
    this.retryAfter = retryAfter;
  }

  public int limit() {
    return limit;
  }

  public Duration retryAfter() {
    return retryAfter;
  }

  public long retryAfterSeconds() {
    return ceilSeconds(retryAfter);
  }

  /// Turns this throttle error into a [ValidationException] on `field`, replacing `:seconds` in
  /// `message` with [#retryAfterSeconds()] (matching Laravel Go's `tooMany.On`).
  public ValidationException on(String field, String message) {
    ValidationErrors errors = new ValidationErrors();
    errors.add(field, message.replace(":seconds", Long.toString(retryAfterSeconds())));
    return new ValidationException(errors);
  }

  private static long ceilSeconds(Duration d) {
    if (d.isZero() || d.isNegative()) {
      return 1L;
    }
    long secs = d.getSeconds();
    return d.getNano() > 0 ? secs + 1L : Math.max(1L, secs);
  }
}
