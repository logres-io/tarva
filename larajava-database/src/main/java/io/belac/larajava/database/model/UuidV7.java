package io.belac.larajava.database.model;

import java.security.SecureRandom;
import java.time.InstantSource;
import java.util.UUID;

/// Time-ordered (version 7, RFC 9562) UUIDs: 48 bits of Unix milliseconds, then the version,
/// 12 random bits, the variant and 62 random bits. Keys created later sort later, which keeps
/// index inserts at the end of the tree.
final class UuidV7 {

  private static final SecureRandom RANDOM = new SecureRandom();
  private static final long MILLIS_MASK = 0xFFFF_FFFF_FFFFL;

  private UuidV7() {}

  /// A new UUID stamped with the clock's current millisecond.
  static UUID next(InstantSource clock) {
    long millis = clock.millis() & MILLIS_MASK;
    long high = (millis << 16) | 0x7000L | (RANDOM.nextLong() & 0x0FFFL);
    long low = (RANDOM.nextLong() & 0x3FFF_FFFF_FFFF_FFFFL) | 0x8000_0000_0000_0000L;
    return new UUID(high, low);
  }
}
