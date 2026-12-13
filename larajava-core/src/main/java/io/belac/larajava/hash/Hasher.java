package io.belac.larajava.hash;

import io.belac.larajava.concurrent.Threads;
import io.belac.larajava.config.Config;
import io.belac.larajava.config.ConfigException;
import io.belac.larajava.foundation.BootContext;
import io.belac.larajava.foundation.ServiceKey;
import java.util.Locale;

/// Password hasher supporting bcrypt (`$2b$`/`$2a$`/`$2y$`) and Argon2id (`$argon2id$v=19$...`),
/// offloading CPU work to [Threads#compute] so virtual-thread carriers are never blocked.
///
/// Verification automatically inspects the stored hash prefix so applications can migrate between
/// bcrypt and Argon2id without invalidating existing passwords; [#needsRehash] flags hashes using a
/// different driver or outdated cost parameters.
public final class Hasher {

  public static final ServiceKey<Hasher> KEY = ServiceKey.create("hasher");

  private final HashDriver driver;
  private final int rounds;
  private final int argon2MemoryKiB;
  private final int argon2TimeCost;
  private final int argon2Threads;
  private final Threads threads;
  private final String dummyHash;

  private Hasher(
      HashDriver driver,
      int rounds,
      int argon2MemoryKiB,
      int argon2TimeCost,
      int argon2Threads,
      Threads threads) {
    if (driver == HashDriver.BCRYPT) {
      if (rounds < Bcrypt.MIN_ROUNDS || rounds > Bcrypt.MAX_ROUNDS) {
        throw new ConfigException(
            "BCRYPT_ROUNDS must be between "
                + Bcrypt.MIN_ROUNDS
                + " and "
                + Bcrypt.MAX_ROUNDS
                + ", not "
                + rounds);
      }
    } else {
      try {
        Argon2id.validateParams(argon2MemoryKiB, argon2TimeCost, argon2Threads);
      } catch (IllegalArgumentException e) {
        throw new ConfigException(e.getMessage());
      }
    }
    this.driver = driver;
    this.rounds = rounds;
    this.argon2MemoryKiB = argon2MemoryKiB;
    this.argon2TimeCost = argon2TimeCost;
    this.argon2Threads = argon2Threads;
    this.threads = threads;
    // Precomputed once at boot so login failures on missing users take the same time as wrong
    // passwords on existing users.
    this.dummyHash = hashSync("larajava-timing-pad");
  }

  /// Service factory: reads `HASH_DRIVER` (`bcrypt` default, or `argon2id`), `BCRYPT_ROUNDS`, and
  /// `ARGON2_MEMORY` / `ARGON2_TIME` / `ARGON2_THREADS`.
  public static Hasher boot(BootContext ctx) {
    Config cfg = ctx.config();
    boolean testing = "testing".equalsIgnoreCase(cfg.environment());
    String driverName = cfg.string("hash.driver", "bcrypt").trim().toLowerCase(Locale.ROOT);
    HashDriver driver =
        switch (driverName) {
          case "bcrypt" -> HashDriver.BCRYPT;
          case "argon2id", "argon2" -> HashDriver.ARGON2ID;
          default ->
              throw new ConfigException(
                  "HASH_DRIVER must be 'bcrypt' or 'argon2id', not '" + driverName + "'");
        };
    int defaultRounds = testing ? 4 : 12;
    int rounds = cfg.integer("bcrypt.rounds", defaultRounds);
    int defaultMemory = testing ? 1024 : Argon2id.DEFAULT_MEMORY_KIB;
    int defaultTime = testing ? 1 : Argon2id.DEFAULT_TIME_COST;
    int memoryKiB = cfg.integer("argon2.memory", defaultMemory);
    int timeCost = cfg.integer("argon2.time", defaultTime);
    int parallelism = cfg.integer("argon2.threads", Argon2id.DEFAULT_PARALLELISM);
    return new Hasher(driver, rounds, memoryKiB, timeCost, parallelism, ctx.threads());
  }

  /// Creates a bcrypt hasher with the given cost `rounds`.
  public static Hasher of(int rounds, Threads threads) {
    return new Hasher(
        HashDriver.BCRYPT,
        rounds,
        Argon2id.DEFAULT_MEMORY_KIB,
        Argon2id.DEFAULT_TIME_COST,
        Argon2id.DEFAULT_PARALLELISM,
        threads);
  }

  /// Creates an Argon2id hasher with explicit memory (KiB), iteration count, and parallelism lanes.
  public static Hasher argon2id(
      int memoryKiB, int timeCost, int parallelism, Threads threads) {
    return new Hasher(HashDriver.ARGON2ID, 12, memoryKiB, timeCost, parallelism, threads);
  }

  public HashDriver driver() {
    return driver;
  }

  public int rounds() {
    return rounds;
  }

  public int argon2MemoryKiB() {
    return argon2MemoryKiB;
  }

  public int argon2TimeCost() {
    return argon2TimeCost;
  }

  public int argon2Threads() {
    return argon2Threads;
  }

  /// Hashes a plaintext password on the CPU thread pool using the configured driver.
  public PasswordHash make(String password) {
    return PasswordHash.of(compute(() -> hashSync(password)));
  }

  public PasswordHash make(Password password) {
    return make(password.value());
  }

  /// Verifies a plaintext password against a stored bcrypt or Argon2id hash on the CPU thread pool.
  public boolean check(String password, String storedHash) {
    return compute(
        () ->
            Argon2id.isArgon2idHash(storedHash)
                ? Argon2id.check(password, storedHash)
                : Bcrypt.check(password, storedHash));
  }

  public boolean check(String password, PasswordHash storedHash) {
    return check(password, storedHash.value());
  }

  public boolean check(Password password, PasswordHash storedHash) {
    return check(password.value(), storedHash.value());
  }

  /// Runs a dummy hash verification to equalize timing when a login lookup finds no user.
  public void checkDummy(String password) {
    check(password, dummyHash);
  }

  /// Whether `storedHash` was created with a different algorithm or cost parameters than this
  /// hasher's active configuration.
  public boolean needsRehash(String storedHash) {
    if (driver == HashDriver.ARGON2ID) {
      return !Argon2id.matchesParams(storedHash, argon2MemoryKiB, argon2TimeCost, argon2Threads);
    }
    return Bcrypt.cost(storedHash) != rounds;
  }

  public boolean needsRehash(PasswordHash storedHash) {
    return needsRehash(storedHash.value());
  }

  private String hashSync(String password) {
    return driver == HashDriver.ARGON2ID
        ? Argon2id.hash(password, argon2MemoryKiB, argon2TimeCost, argon2Threads)
        : Bcrypt.hash(password, rounds);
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
