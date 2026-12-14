package dev.seroni.database;

import java.sql.Connection;
import java.util.concurrent.ScheduledFuture;
import org.jspecify.annotations.Nullable;

/// One physical connection and what the pool knows about it. Made once per connection and
/// handed to each borrower in turn, so borrowing allocates nothing.
final class PooledConnection {

  final Connection connection;
  final long createdNanos;
  final long lifetimeNanos;

  /// When it was last borrowed or validated. Only its current holder, or the pool while idle, writes it.
  volatile long lastUsedNanos;

  /// Scheduled leak-detection task while borrowed (null unless `DB_LEAK_DETECTION` is positive).
  volatile @Nullable ScheduledFuture<?> leakTask;

  PooledConnection(Connection connection, long createdNanos, long lifetimeNanos) {
    this.connection = connection;
    this.createdNanos = createdNanos;
    this.lifetimeNanos = lifetimeNanos;
    this.lastUsedNanos = createdNanos;
  }
}
