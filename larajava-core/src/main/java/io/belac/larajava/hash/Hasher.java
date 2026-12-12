package io.belac.larajava.hash;

import io.belac.larajava.concurrent.Threads;
import io.belac.larajava.config.ConfigException;
import io.belac.larajava.foundation.BootContext;
import io.belac.larajava.foundation.ServiceKey;

/// Bcrypt password hasher that offloads CPU work to [Threads#compute] so virtual-thread carriers
/// are never blocked during password hashing or verification.
public final class Hasher {

  public static final ServiceKey<Hasher> KEY = ServiceKey.create("hasher");

  private final int rounds;
  private final Threads threads;
  private final String dummyHash;

  private Hasher(int rounds, Threads threads) {
    if (rounds < Bcrypt.MIN_ROUNDS || rounds > Bcrypt.MAX_ROUNDS) {
      throw new ConfigException(
          "BCRYPT_ROUNDS must be between " + Bcrypt.MIN_ROUNDS + " and " + Bcrypt.MAX_ROUNDS
              + ", not " + rounds);
    }
    this.rounds = rounds;
    this.threads = threads;
    // Precomputed once at boot so login failures on missing users take the same time as wrong
    // passwords on existing users.
    this.dummyHash = Bcrypt.hash("larajava-timing-pad", rounds);
  }

  /// Service factory: reads `BCRYPT_ROUNDS` (default 12; default 4 when `APP_ENV=testing`).
  public static Hasher boot(BootContext ctx) {
    int defaultRounds = "testing".equalsIgnoreCase(ctx.config().environment()) ? 4 : 12;
    int rounds = ctx.config().integer("bcrypt.rounds", defaultRounds);
    return new Hasher(rounds, ctx.threads());
  }

  public static Hasher of(int rounds, Threads threads) {
    return new Hasher(rounds, threads);
  }

  public int rounds() {
    return rounds;
  }

  /// Hashes a plaintext password on the CPU thread pool.
  public PasswordHash make(String password) {
    return PasswordHash.of(compute(() -> Bcrypt.hash(password, rounds)));
  }

  public PasswordHash make(Password password) {
    return make(password.value());
  }

  /// Verifies a plaintext password against a stored bcrypt hash on the CPU thread pool.
  public boolean check(String password, String storedHash) {
    return compute(() -> Bcrypt.check(password, storedHash));
  }

  public boolean check(String password, PasswordHash storedHash) {
    return check(password, storedHash.value());
  }

  public boolean check(Password password, PasswordHash storedHash) {
    return check(password.value(), storedHash.value());
  }

  /// Runs a dummy bcrypt verification to equalize timing when a login lookup finds no user.
  public void checkDummy(String password) {
    check(password, dummyHash);
  }

  /// Whether `storedHash` was created with a different cost factor than this hasher's rounds.
  public boolean needsRehash(String storedHash) {
    int cost = Bcrypt.cost(storedHash);
    return cost != rounds;
  }

  public boolean needsRehash(PasswordHash storedHash) {
    return needsRehash(storedHash.value());
  }

  private <T> T compute(java.util.concurrent.Callable<T> work) {
    try {
      return threads.compute(work);
    } catch (RuntimeException e) {
      throw e;
    } catch (Exception e) {
      throw new IllegalStateException("password hashing failed", e);
    }
  }
}
