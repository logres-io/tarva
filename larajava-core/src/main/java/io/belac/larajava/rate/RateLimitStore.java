package io.belac.larajava.rate;

import java.time.InstantSource;

/// Storage backend for token-bucket rate-limit counters.
public interface RateLimitStore {

  /// Checks capacity without consuming a token; throws [TooManyAttemptsException] if exhausted.
  Quota check(String key, Limit limit, InstantSource clock);

  /// Consumes 1 token when available, or throws [TooManyAttemptsException] without consuming.
  Quota attempt(String key, Limit limit, InstantSource clock);

  /// Consumes 1 token unconditionally (clamped at 0), returning the resulting [Quota].
  Quota hit(String key, Limit limit, InstantSource clock);

  /// Clears all buckets associated with `key`.
  void clear(String key);
}
