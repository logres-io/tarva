package io.belac.larajava.session;

import java.time.Duration;
import org.jspecify.annotations.Nullable;

/// Backend storage for serialized session payloads (memory, file, database, Redis, or custom).
///
/// The framework serializes and optionally encrypts the session payload before calling
/// [#write(String, String, Duration, SessionIdentity, boolean)], so stores save and return
/// payloads unchanged.
public interface SessionStore {

  /// Returns the payload stored under `id`, or `null` when missing or idle longer than `lifetime`.
  @Nullable String read(String id, Duration lifetime);

  /// Stores `payload` under `id`. When `existing` is true, stores should update only if the record
  /// still exists so a session destroyed concurrently (such as by a logout) is not resurrected.
  void write(
      String id,
      String payload,
      Duration lifetime,
      SessionIdentity identity,
      boolean existing);

  /// Deletes the session stored under `id`.
  void destroy(String id);

  /// Deletes sessions that have been idle longer than `lifetime`.
  default void collectGarbage(Duration lifetime) {}

  /// Deletes all sessions belonging to `userId` except `keepSessionId`.
  default void destroyOthers(String userId, String keepSessionId) {}
}
