package io.belac.larajava.rate;

import io.belac.larajava.auth.Auth;
import io.belac.larajava.http.Handler;
import io.belac.larajava.http.Middleware;
import io.belac.larajava.http.Request;
import io.belac.larajava.http.Response;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// Route rate-limiting middleware, matching Laravel Go's `middleware.Throttle` and Rust's
/// `Throttle`. Immutable: every chaining method returns a new instance.
///
/// ```java
/// r.post("/messages", Messages::store).middleware(Throttle.perMinute(60));
/// r.post("/exports", Exports::store)
///     .middleware(Throttle.perMinute(10).and(Limit.perDay(100)).bucket("exports"));
/// ```
public final class Throttle implements Middleware {

  private final List<Limit> limits;
  private final @Nullable String bucket;
  private final @Nullable String customKey;
  private final boolean global;

  private Throttle(
      List<Limit> limits,
      @Nullable String bucket,
      @Nullable String customKey,
      boolean global) {
    this.limits = List.copyOf(limits);
    this.bucket = bucket;
    this.customKey = customKey;
    this.global = global;
  }

  public static Throttle of(Limit limit) {
    return new Throttle(List.of(limit), null, null, false);
  }

  public static Throttle perSecond(int maxAttempts) {
    return of(Limit.perSecond(maxAttempts));
  }

  public static Throttle perMinute(int maxAttempts) {
    return of(Limit.perMinute(maxAttempts));
  }

  public static Throttle perHour(int maxAttempts) {
    return of(Limit.perHour(maxAttempts));
  }

  public static Throttle perDay(int maxAttempts) {
    return of(Limit.perDay(maxAttempts));
  }

  public static Throttle per(int maxAttempts, Duration decay) {
    return of(Limit.per(maxAttempts, decay));
  }

  /// Adds extra rate-limit windows; a request must pass every limit.
  public Throttle and(Limit... extra) {
    List<Limit> next = new ArrayList<>(limits.size() + extra.length);
    next.addAll(limits);
    for (Limit l : extra) {
      next.add(l);
    }
    return new Throttle(next, bucket, customKey, global);
  }

  /// Gives this throttle an isolated bucket name so routes do not share counters.
  public Throttle bucket(String name) {
    return new Throttle(limits, name, customKey, global);
  }

  /// Keys counts by `key` instead of the authenticated user ID or client IP address.
  public Throttle by(String key) {
    return new Throttle(limits, bucket, key, false);
  }

  /// Shares one counter across all clients.
  public Throttle global() {
    return new Throttle(limits, bucket, null, true);
  }

  @Override
  public Response handle(Request request, Handler next) throws Exception {
    String key = resolveKey(request);
    Quota quota = RateLimit.attempt(key, limits);
    Response response = next.handle(request);
    return response
        .withHeader("X-RateLimit-Limit", Integer.toString(quota.limit()))
        .withHeader("X-RateLimit-Remaining", Integer.toString(quota.remaining()));
  }

  private String resolveKey(Request request) {
    String prefix;
    if (bucket != null && !bucket.isEmpty()) {
      prefix = "throttle:bucket:" + bucket;
    } else {
      StringBuilder sb = new StringBuilder("throttle:");
      for (int i = 0; i < limits.size(); i++) {
        if (i > 0) {
          sb.append(',');
        }
        Limit l = limits.get(i);
        sb.append(l.maxAttempts()).append('/').append(l.decay().toNanos());
      }
      prefix = sb.toString();
    }
    if (customKey != null) {
      return prefix + ":key:" + customKey;
    }
    if (global) {
      return prefix + ":global";
    }
    if (Auth.check()) {
      Object id = Auth.id();
      if (id != null) {
        return prefix + ":user:" + id;
      }
    }
    String ip = request.remoteAddress();
    return prefix + ":ip:" + (ip == null || ip.isEmpty() ? "127.0.0.1" : ip);
  }
}
