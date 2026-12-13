package io.belac.larajava.broadcast;

import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// An event that broadcasts over WebSockets via [Broadcast#send(ShouldBroadcast)].
///
/// By default, broadcasts triggered inside a database transaction wait for the transaction to
/// commit (via [io.belac.larajava.foundation.AfterCommit]); override [#broadcastImmediately()]
/// to return `true` to send immediately.
public interface ShouldBroadcast {

  /// Channels receiving this broadcast.
  List<Channel> broadcastOn();

  /// Event name delivered to subscribers; defaults to the class simple name.
  default String broadcastAs() {
    return getClass().getSimpleName();
  }

  /// JSON-serializable event payload.
  Map<String, @Nullable Object> broadcastWith();

  /// Whether to send immediately even inside an uncommitted database transaction.
  default boolean broadcastImmediately() {
    return false;
  }
}
