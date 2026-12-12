package io.belac.larajava.rate;

import io.belac.larajava.foundation.BootContext;
import io.belac.larajava.foundation.ServiceKey;
import java.time.InstantSource;
import java.util.List;

/// Application rate-limiting service backed by a [RateLimitStore].
public final class RateLimiter {

  public static final ServiceKey<RateLimiter> KEY = ServiceKey.create("rate_limiter");

  private final RateLimitStore store;
  private final InstantSource clock;

  public RateLimiter(RateLimitStore store, InstantSource clock) {
    this.store = store;
    this.clock = clock;
  }

  /// Boots the default rate limiter (`memory`, or `discard` when `CACHE_STORE=discard`).
  public static RateLimiter boot(BootContext ctx) {
    String driver = ctx.config().string("cache.store", "memory");
    RateLimitStore store = "discard".equalsIgnoreCase(driver)
        ? DiscardRateLimitStore.INSTANCE
        : new MemoryRateLimitStore();
    return new RateLimiter(store, ctx.clock());
  }

  public Quota attempt(String key, Limit first, Limit... extra) {
    if (extra.length == 0) {
      return store.attempt(key, first, clock);
    }
    // Check all secondary limits first so a blocked secondary limit never burns primary tokens.
    checkAll(key, first, extra);
    Quota tightest = store.attempt(key, first, clock);
    for (Limit limit : extra) {
      Quota q = store.attempt(key, limit, clock);
      if (q.remaining() < tightest.remaining()) {
        tightest = q;
      }
    }
    return tightest;
  }

  public Quota attempt(String key, List<Limit> limits) {
    if (limits.isEmpty()) {
      throw new IllegalArgumentException("at least one Limit is required");
    }
    if (limits.size() == 1) {
      return store.attempt(key, limits.getFirst(), clock);
    }
    TooManyAttemptsException worst = null;
    for (Limit limit : limits) {
      try {
        store.check(key, limit, clock);
      } catch (TooManyAttemptsException e) {
        if (worst == null || e.retryAfter().compareTo(worst.retryAfter()) > 0) {
          worst = e;
        }
      }
    }
    if (worst != null) {
      throw worst;
    }
    Quota tightest = null;
    for (Limit limit : limits) {
      Quota q = store.attempt(key, limit, clock);
      if (tightest == null || q.remaining() < tightest.remaining()) {
        tightest = q;
      }
    }
    return tightest;
  }

  public Quota check(String key, Limit first, Limit... extra) {
    return checkAll(key, first, extra);
  }

  public Quota hit(String key, Limit first, Limit... extra) {
    Quota tightest = store.hit(key, first, clock);
    for (Limit limit : extra) {
      Quota q = store.hit(key, limit, clock);
      if (q.remaining() < tightest.remaining()) {
        tightest = q;
      }
    }
    return tightest;
  }

  public void clear(String key) {
    store.clear(key);
  }

  public int remaining(String key, Limit limit) {
    try {
      return store.check(key, limit, clock).remaining();
    } catch (TooManyAttemptsException e) {
      return 0;
    }
  }

  private Quota checkAll(String key, Limit first, Limit... extra) {
    TooManyAttemptsException worst = null;
    Quota tightest = null;
    try {
      tightest = store.check(key, first, clock);
    } catch (TooManyAttemptsException e) {
      worst = e;
    }
    for (Limit limit : extra) {
      try {
        Quota q = store.check(key, limit, clock);
        if (tightest == null || q.remaining() < tightest.remaining()) {
          tightest = q;
        }
      } catch (TooManyAttemptsException e) {
        if (worst == null || e.retryAfter().compareTo(worst.retryAfter()) > 0) {
          worst = e;
        }
      }
    }
    if (worst != null) {
      throw worst;
    }
    return tightest;
  }
}
