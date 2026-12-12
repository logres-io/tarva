package io.belac.larajava.http.vertx;

import io.vertx.core.buffer.Buffer;
import org.jspecify.annotations.Nullable;

/// Gathers one request's body on the event loop, up to the size limit. Touched only by that
/// loop, so it needs no locking.
final class BodyCollector {

  private static final byte[] EMPTY = new byte[0];

  private final long limit;
  private final int initialCapacity;
  private @Nullable Buffer buffer;
  private long size;
  private boolean tooLarge;

  BodyCollector(long limit, long declaredLength) {
    this.limit = limit;
    this.initialCapacity = (int) Math.min(Math.max(declaredLength, 0), Math.min(limit, 64 * 1024));
  }

  /// Adds a chunk. Returns false, once, when the body passes the limit.
  boolean add(Buffer chunk) {
    if (tooLarge) {
      return true;
    }
    size += chunk.length();
    if (size > limit) {
      tooLarge = true;
      buffer = null;
      return false;
    }
    Buffer b = buffer;
    if (b == null) {
      b = Buffer.buffer(Math.max(initialCapacity, chunk.length()));
      buffer = b;
    }
    b.appendBuffer(chunk);
    return true;
  }

  boolean tooLarge() {
    return tooLarge;
  }

  /// The body as an exactly sized array.
  byte[] bytes() {
    Buffer b = buffer;
    return b == null || b.length() == 0 ? EMPTY : b.getBytes();
  }
}
