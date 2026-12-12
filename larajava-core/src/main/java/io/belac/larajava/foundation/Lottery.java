package io.belac.larajava.foundation;

import io.belac.larajava.ValueBased;
import java.util.concurrent.ThreadLocalRandom;

/// Probabilistic execution odds, like Laravel's `Lottery::odds(2, 100)`.
@ValueBased
public record Lottery(int chances, int outOf) {

  public Lottery {
    if (chances < 0) {
      throw new IllegalArgumentException("lottery chances must not be negative, not " + chances);
    }
    if (outOf < 1) {
      throw new IllegalArgumentException("lottery outOf must be at least 1, not " + outOf);
    }
  }

  /// Odds of `chances` in `outOf` (for example `Lottery.odds(2, 100)`).
  public static Lottery odds(int chances, int outOf) {
    return new Lottery(chances, outOf);
  }

  /// Draws once and returns whether the lottery won.
  public boolean wins() {
    if (chances <= 0) {
      return false;
    }
    if (chances >= outOf) {
      return true;
    }
    return ThreadLocalRandom.current().nextInt(outOf) < chances;
  }
}
