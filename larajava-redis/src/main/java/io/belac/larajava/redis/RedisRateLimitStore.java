package io.belac.larajava.redis;

import io.belac.larajava.rate.Limit;
import io.belac.larajava.rate.Quota;
import io.belac.larajava.rate.RateLimitStore;
import io.belac.larajava.rate.TokenBucket;
import io.belac.larajava.rate.TooManyAttemptsException;
import java.time.Instant;
import java.time.InstantSource;
import java.util.List;

/// Redis/Valkey-backed atomic token-bucket [RateLimitStore]. All limit spans for a given key share
/// one Redis Hash so [clear(String)] removes every window atomically in a single `DEL`.
public final class RedisRateLimitStore implements RateLimitStore {

  // ARGV: [1]=span, [2]=maxAttempts, [3]=decayMs, [4]=nowMs, [5]=mode (0=check, 1=attempt, 2=hit)
  private static final String LUA_TOKEN_BUCKET = """
      local tField = ARGV[1] .. ':t'
      local uField = ARGV[1] .. ':u'
      local maxAttempts = tonumber(ARGV[2])
      local decayMs = tonumber(ARGV[3])
      local nowMs = tonumber(ARGV[4])
      local mode = tonumber(ARGV[5])

      local rawTokens = redis.call('HGET', KEYS[1], tField)
      local rawUpdated = redis.call('HGET', KEYS[1], uField)
      local current = maxAttempts
      if rawTokens and rawUpdated then
        local elapsed = math.max(0, nowMs - tonumber(rawUpdated))
        local refilled = tonumber(rawTokens) + elapsed * (maxAttempts / decayMs)
        current = math.min(maxAttempts, math.max(0, refilled))
      end

      if mode == 0 then
        if current < 1.0 then
          return {0, tostring(current)}
        end
        return {1, tostring(current)}
      end

      if mode == 1 and current < 1.0 then
        redis.call('HSET', KEYS[1], tField, tostring(current), uField, tostring(nowMs))
        if redis.call('PTTL', KEYS[1]) < decayMs then
          redis.call('PEXPIRE', KEYS[1], decayMs)
        end
        return {0, tostring(current)}
      end

      local next = math.max(0, current - 1.0)
      redis.call('HSET', KEYS[1], tField, tostring(next), uField, tostring(nowMs))
      if redis.call('PTTL', KEYS[1]) < decayMs then
        redis.call('PEXPIRE', KEYS[1], decayMs)
      end
      return {1, tostring(next)}
      """;

  private final RedisClient client;
  private final String prefix;

  public RedisRateLimitStore(RedisClient client) {
    this(client, "larajava_rl:");
  }

  public RedisRateLimitStore(RedisClient client, String prefix) {
    this.client = client;
    this.prefix = prefix;
  }

  @Override
  public Quota check(String key, Limit limit, InstantSource clock) {
    return run(key, limit, clock, 0);
  }

  @Override
  public Quota attempt(String key, Limit limit, InstantSource clock) {
    return run(key, limit, clock, 1);
  }

  @Override
  public Quota hit(String key, Limit limit, InstantSource clock) {
    return run(key, limit, clock, 2);
  }

  @Override
  public void clear(String key) {
    client.del(prefix + key);
  }

  private Quota run(String key, Limit limit, InstantSource clock, int mode) {
    Instant now = clock.instant();
    long nowMs = now.toEpochMilli();
    long decayMs = Math.max(1L, limit.decay().toMillis());
    RespValue reply = client.eval(
        LUA_TOKEN_BUCKET,
        List.of(prefix + key),
        List.of(
            limit.spanKey(),
            Integer.toString(limit.maxAttempts()),
            Long.toString(decayMs),
            Long.toString(nowMs),
            Integer.toString(mode)));
    if (!(reply instanceof RespArray arr) || arr.elements() == null || arr.elements().size() < 2) {
      throw new RedisException("unexpected rate limit Lua reply: " + reply);
    }
    long allowed = RedisClient.asLong(arr.elements().get(0));
    byte[] tokBytes = RedisConnection.asBytes(arr.elements().get(1));
    double tokens = tokBytes == null ? 0.0 : Double.parseDouble(new String(tokBytes));
    if (allowed == 0L) {
      throw new TooManyAttemptsException(limit.maxAttempts(), TokenBucket.retryAfter(tokens, limit));
    }
    return new Quota(
        limit.maxAttempts(), (int) Math.floor(tokens), TokenBucket.resetAt(tokens, now, limit));
  }
}
