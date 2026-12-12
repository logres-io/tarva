package io.belac.larajava.queue;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/// Mutable queue entry held inside [MemoryQueueDriver].
final class MemoryQueueEntry {

  final String id;
  final String queue;
  final String name;
  final String payloadJson;
  final Instant createdAt;
  final @Nullable Instant retryUntil;

  int attempts;
  int exceptions;
  Instant availableAt;
  @Nullable Instant reservedAt;

  MemoryQueueEntry(
      String id,
      String queue,
      String name,
      String payloadJson,
      Instant createdAt,
      Instant availableAt,
      @Nullable Instant retryUntil) {
    this.id = id;
    this.queue = queue;
    this.name = name;
    this.payloadJson = payloadJson;
    this.createdAt = createdAt;
    this.availableAt = availableAt;
    this.retryUntil = retryUntil;
  }

  QueuedJob snapshot() {
    return new QueuedJob(
        id, queue, name, payloadJson, attempts, exceptions, createdAt, availableAt, retryUntil);
  }
}
