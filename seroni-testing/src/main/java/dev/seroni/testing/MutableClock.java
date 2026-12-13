package dev.seroni.testing;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.time.temporal.ChronoUnit;
import java.util.concurrent.atomic.AtomicReference;

/// A clock a test moves by hand with Laravel-style time travel helpers (`travel`, `travelTo`,
/// `travelBack`, `freezeSecond`). Pass it to `withClock` and read time through the app's clock.
public final class MutableClock implements InstantSource {

  private final Instant initial;
  private final AtomicReference<Instant> now;

  public MutableClock(Instant start) {
    this.initial = start;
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

  /// Moves the clock forward (or backward with a negative duration), matching Laravel's `travel()`.
  public MutableClock travel(Duration by) {
    advance(by);
    return this;
  }

  /// Runs `body` with the clock shifted by `by`, then restores the previous instant automatically.
  public void travel(Duration by, Runnable body) {
    Instant previous = now.get();
    advance(by);
    try {
      body.run();
    } finally {
      now.set(previous);
    }
  }

  /// Moves the clock to an exact `instant`, matching Laravel's `travelTo()`.
  public MutableClock travelTo(Instant instant) {
    set(instant);
    return this;
  }

  /// Resets the clock back to its initial start instant, matching Laravel's `travelBack()`.
  public MutableClock travelBack() {
    now.set(initial);
    return this;
  }

  /// Truncates sub-second precision on the current instant, matching Laravel's `freezeSecond()`.
  public MutableClock freezeSecond() {
    now.updateAndGet(t -> t.truncatedTo(ChronoUnit.SECONDS));
    return this;
  }
}
