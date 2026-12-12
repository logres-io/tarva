package io.belac.larajava.testing;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.concurrent.atomic.AtomicReference;

/// A clock a test moves by hand. Pass it to `withClock` and read time through the app's clock.
public final class MutableClock implements InstantSource {

  // Owned by the test; read by any thread the app runs on.
  private final AtomicReference<Instant> now;

  public MutableClock(Instant start) {
    this.now = new AtomicReference<>(start);
  }

  /// A clock starting at 2026-01-01T00:00:00Z.
  public static MutableClock startingAtEpochOf2026() {
    return new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
  }

  @Override
  public Instant instant() {
    return now.get();
  }

  public void set(Instant instant) {
    now.set(instant);
  }

  public void advance(Duration by) {
    now.updateAndGet(t -> t.plus(by));
  }
}
