package io.belac.larajava.database.rate;

import io.belac.larajava.database.Database;
import io.belac.larajava.database.Row;
import io.belac.larajava.database.Values;
import io.belac.larajava.rate.Limit;
import io.belac.larajava.rate.Quota;
import io.belac.larajava.rate.RateLimitStore;
import io.belac.larajava.rate.TokenBucket;
import io.belac.larajava.rate.TooManyAttemptsException;
import io.belac.larajava.foundation.Lottery;
import java.time.Instant;
import java.time.InstantSource;
import java.util.List;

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
    try {
      return db.transactionValue(() -> {
        List<RateLimitRow> rows = db.table(table)
            .select("tokens", "updated_at_nanos", "expires_at_nanos")
            .whereEq("bucket_key", bucketKey)
            .lockForUpdate()
            .get(DatabaseRateLimitStore::mapRow);
        double current;
        if (rows.isEmpty() || rows.getFirst().expiresAtNanos() <= nowNanos) {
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
        if (rows.isEmpty()) {
          db.table(table).insert(Values.of(
              "bucket_key", bucketKey,
              "base_key", key,
              "tokens", next,
              "updated_at_nanos", nowNanos,
              "expires_at_nanos", expires));
        } else {
          db.table(table).whereEq("bucket_key", bucketKey).update(Values.of(
              "tokens", next,
              "updated_at_nanos", nowNanos,
              "expires_at_nanos", expires));
        }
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
