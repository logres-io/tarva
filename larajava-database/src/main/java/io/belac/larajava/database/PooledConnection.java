package io.belac.larajava.database;

import java.sql.Connection;

/// One physical connection and what the pool knows about it. Made once per connection and
/// handed to each borrower in turn, so borrowing allocates nothing.
final class PooledConnection {

  final Connection connection;
  final long createdNanos;
  final long lifetimeNanos;

  /// When it was last borrowed. Only its current holder, or the pool while it is idle, writes it.
  volatile long lastUsedNanos;

  PooledConnection(Connection connection, long createdNanos, long lifetimeNanos) {
    this.connection = connection;
    this.createdNanos = createdNanos;
    this.lifetimeNanos = lifetimeNanos;
    this.lastUsedNanos = createdNanos;
  }
}
