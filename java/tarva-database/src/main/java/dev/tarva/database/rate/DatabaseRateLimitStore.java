package dev.tarva.database.rate;

import dev.tarva.database.Database;
import dev.tarva.database.Row;
import dev.tarva.database.Values;
import dev.tarva.rate.Limit;
import dev.tarva.rate.Quota;
import dev.tarva.rate.RateLimitStore;
import dev.tarva.rate.TokenBucket;
import dev.tarva.rate.TooManyAttemptsException;
import dev.tarva.foundation.Lottery;
import java.time.Instant;
import java.time.InstantSource;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// Database-backed [RateLimitStore] sharing token-bucket state across application servers.
public final class DatabaseRateLimitStore implements RateLimitStore {

  private static final Lottery GC = Lottery.odds(2, 100);

  private final Database db;
  private final String table;

  public DatabaseRateLimitStore(Database db) {
    this(db, RateLimitSchema.DEFAULT_TABLE);
  }

  public DatabaseRateLimitStore(Database db, String table) {
    this.db = db;
    this.table = table;
  }

  @Override
  public Quota check(String key, Limit limit, InstantSource clock) {
    Instant now = clock.instant();
    long nowNanos = TokenBucket.toNanos(now);
    String bucketKey = bucketKey(key, limit);
    List<RateLimitRow> rows = db.table(table)
        .select("tokens", "updated_at_nanos", "expires_at_nanos")
        .whereEq("bucket_key", bucketKey)
        .get(DatabaseRateLimitStore::mapRow);
    double tokens;
    if (rows.isEmpty() || rows.getFirst().expiresAtNanos() <= nowNanos) {
      tokens = limit.maxAttempts();
    } else {
      RateLimitRow r = rows.getFirst();
      tokens = TokenBucket.refill(r.tokens(), r.updatedAtNanos(), nowNanos, limit);
    }
    if (tokens < 1.0) {
      throw new TooManyAttemptsException(limit.maxAttempts(), TokenBucket.retryAfter(tokens, limit));
    }
    return new Quota(limit.maxAttempts(), (int) Math.floor(tokens), TokenBucket.resetAt(tokens, now, limit));
  }

  @Override
  public Quota attempt(String key, Limit limit, InstantSource clock) {
    return update(key, limit, clock, true);
  }

  @Override
  public Quota hit(String key, Limit limit, InstantSource clock) {
    return update(key, limit, clock, false);
  }

  @Override
  public void clear(String key) {
    db.table(table).whereEq("base_key", key).delete();
  }

  private Quota update(String key, Limit limit, InstantSource clock, boolean rejectWhenEmpty) {
    Instant now = clock.instant();
    long nowNanos = TokenBucket.toNanos(now);
    long expires = nowNanos + limit.decay().toNanos();
    String bucketKey = bucketKey(key, limit);
    if (GC.wins()) {
      db.table(table).whereLe("expires_at_nanos", nowNanos).delete();
    }
    // A missing row is added outside the transaction: on MySQL the lock on a missing row makes
    // concurrent inserts deadlock.
    for (int attempt = 0; attempt < 100; attempt++) {
      Quota quota = take(bucketKey, limit, now, rejectWhenEmpty);
      if (quota != null) {
        return quota;
      }
      db.table(table).insertIfAbsent(Values.of(
          "bucket_key", bucketKey,
          "base_key", key,
          "tokens", (double) limit.maxAttempts(),
          "updated_at_nanos", nowNanos,
          "expires_at_nanos", expires));
    }
    throw new IllegalStateException("the rate-limit row kept disappearing");
  }

  /// Takes one token while no other server can, or returns null when the bucket has no row yet.
  private @Nullable Quota take(
      String bucketKey, Limit limit, Instant now, boolean rejectWhenEmpty) {
    long nowNanos = TokenBucket.toNanos(now);
    long expires = nowNanos + limit.decay().toNanos();
    try {
      return db.transactionValueWithAttempts(5, () -> {
        List<RateLimitRow> rows = db.table(table)
            .select("tokens", "updated_at_nanos", "expires_at_nanos")
            .whereEq("bucket_key", bucketKey)
            .lockForUpdate()
            .get(DatabaseRateLimitStore::mapRow);
        if (rows.isEmpty()) {
          return null;
        }
        double current;
        if (rows.getFirst().expiresAtNanos() <= nowNanos) {
          current = limit.maxAttempts();
        } else {
          RateLimitRow r = rows.getFirst();
          current = TokenBucket.refill(r.tokens(), r.updatedAtNanos(), nowNanos, limit);
        }
        if (rejectWhenEmpty && current < 1.0) {
          throw new TooManyAttemptsException(
              limit.maxAttempts(), TokenBucket.retryAfter(current, limit));
        }
        double next = Math.max(0.0, current - 1.0);
        db.table(table).whereEq("bucket_key", bucketKey).update(Values.of(
            "tokens", next,
            "updated_at_nanos", nowNanos,
            "expires_at_nanos", expires));
        return new Quota(
            limit.maxAttempts(),
            (int) Math.floor(next),
            TokenBucket.resetAt(next, now, limit));
      });
    } catch (RuntimeException e) {
      throw e;
    } catch (Exception e) {
      throw new IllegalStateException("rate-limit database update failed", e);
    }
  }

  private static RateLimitRow mapRow(Row row) {
    return new RateLimitRow(
        row.doubleValue("tokens"),
        row.longValue("updated_at_nanos"),
        row.longValue("expires_at_nanos"));
  }

  private static String bucketKey(String key, Limit limit) {
    return key + "|" + limit.decay().toNanos();
  }
}
