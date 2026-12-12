package io.belac.larajava.redis;

import io.belac.larajava.cache.CacheException;
import io.belac.larajava.cache.CacheStore;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.InstantSource;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// Redis/Valkey-backed [CacheStore] supporting byte-level caching, atomic owner-checked locks, and
/// distributed counting semaphores via atomic Lua scripts on Redis Sorted Sets (ZSETs).
public final class RedisCacheStore implements CacheStore {

  private static final String LUA_INCREMENT = """
      if redis.call('EXISTS', KEYS[1]) == 0 then
        return nil
      end
      return redis.call('INCRBY', KEYS[1], ARGV[1])
      """;

  private static final String LUA_INCREMENT_OR_ADD = """
      local exists = redis.call('EXISTS', KEYS[1])
      local val = redis.call('INCRBY', KEYS[1], ARGV[1])
      if exists == 0 then
        redis.call('PEXPIRE', KEYS[1], ARGV[2])
      end
      return val
      """;

  private static final String LUA_RELEASE_LOCK = """
      if redis.call('GET', KEYS[1]) == ARGV[1] then
        return redis.call('DEL', KEYS[1])
      end
      return 0
      """;

  private static final String LUA_REFRESH_LOCK = """
      local current = redis.call('GET', KEYS[1])
      if (not current) or current == ARGV[1] then
        redis.call('SET', KEYS[1], ARGV[1], 'PX', ARGV[2])
        return 1
      end
      return 0
      """;

  private static final String LUA_SEMAPHORE_ACQUIRE = """
      redis.call('ZREMRANGEBYSCORE', KEYS[1], '-inf', ARGV[1])
      local ttlMs = tonumber(ARGV[4])
      if redis.call('ZSCORE', KEYS[1], ARGV[2]) then
        redis.call('ZADD', KEYS[1], ARGV[3], ARGV[2])
        if redis.call('PTTL', KEYS[1]) < ttlMs then
          redis.call('PEXPIRE', KEYS[1], ttlMs)
        end
        return 1
      end
      if redis.call('ZCARD', KEYS[1]) < tonumber(ARGV[5]) then
        redis.call('ZADD', KEYS[1], ARGV[3], ARGV[2])
        if redis.call('PTTL', KEYS[1]) < ttlMs then
          redis.call('PEXPIRE', KEYS[1], ttlMs)
        end
        return 1
      end
      return 0
      """;

  private static final String LUA_SEMAPHORE_RELEASE = """
      return redis.call('ZREM', KEYS[1], ARGV[1])
      """;

  private static final String LUA_SEMAPHORE_REFRESH = """
      redis.call('ZREMRANGEBYSCORE', KEYS[1], '-inf', ARGV[1])
      local ttlMs = tonumber(ARGV[4])
      if redis.call('ZSCORE', KEYS[1], ARGV[2]) then
        redis.call('ZADD', KEYS[1], ARGV[3], ARGV[2])
        if redis.call('PTTL', KEYS[1]) < ttlMs then
          redis.call('PEXPIRE', KEYS[1], ttlMs)
        end
        return 1
      end
      return 0
      """;

  private static final String LUA_SEMAPHORE_ACTIVE = """
      redis.call('ZREMRANGEBYSCORE', KEYS[1], '-inf', ARGV[1])
      return redis.call('ZCARD', KEYS[1])
      """;

  private final RedisClient client;
  private final InstantSource clock;

  public RedisCacheStore(RedisClient client, InstantSource clock) {
    this.client = client;
    this.clock = clock;
  }

  @Override
  public @Nullable byte[] get(String key) {
    return client.get(key);
  }

  @Override
  public void put(String key, byte[] value, Duration ttl) {
    long ttlMs = ttl.toMillis();
    if (ttlMs <= 0) {
      client.del(key);
      return;
    }
    client.setPx(key, value, ttlMs);
  }

  @Override
  public boolean add(String key, byte[] value, Duration ttl) {
    long ttlMs = ttl.toMillis();
    if (ttlMs <= 0) {
      return false;
    }
    return client.setNxPx(key, value, ttlMs);
  }

  @Override
  public boolean touch(String key, Duration ttl) {
    long ttlMs = ttl.toMillis();
    if (ttlMs <= 0) {
      return client.del(key) > 0;
    }
    return client.pexpire(key, ttlMs);
  }

  @Override
  public @Nullable Long increment(String key, long by) {
    try {
      RespValue reply = client.eval(LUA_INCREMENT, List.of(key), List.of(Long.toString(by)));
      if (reply instanceof RespBulk b && b.value() == null) {
        return null;
      }
      return RedisClient.asLong(reply);
    } catch (RedisException e) {
      throw new CacheException("failed to increment cache key '" + key + "'", e);
    }
  }

  @Override
  public long incrementOrAdd(String key, long by, Duration ttl) {
    long ttlMs = Math.max(1L, ttl.toMillis());
    try {
      RespValue reply = client.eval(
          LUA_INCREMENT_OR_ADD,
          List.of(key),
          List.of(Long.toString(by), Long.toString(ttlMs)));
      return RedisClient.asLong(reply);
    } catch (RedisException e) {
      throw new CacheException("failed to increment cache key '" + key + "'", e);
    }
  }

  @Override
  public void forget(String key) {
    client.del(key);
  }

  @Override
  public void flush() {
    client.flushDb();
  }

  @Override
  public boolean acquireLock(String name, String owner, Duration ttl) {
    long ttlMs = ttl.toMillis();
    if (ttlMs <= 0) {
      return false;
    }
    return client.setNxPx(name, owner.getBytes(StandardCharsets.UTF_8), ttlMs);
  }

  @Override
  public boolean releaseLock(String name, String owner) {
    RespValue reply = client.eval(LUA_RELEASE_LOCK, List.of(name), List.of(owner));
    return RedisClient.asLong(reply) > 0;
  }

  @Override
  public boolean refreshLock(String name, String owner, Duration ttl) {
    long ttlMs = ttl.toMillis();
    if (ttlMs <= 0) {
      return false;
    }
    RespValue reply = client.eval(
        LUA_REFRESH_LOCK, List.of(name), List.of(owner, Long.toString(ttlMs)));
    return RedisClient.asLong(reply) == 1L;
  }

  @Override
  public void forceReleaseLock(String name) {
    client.del(name);
  }

  @Override
  public @Nullable String lockOwner(String name) {
    byte[] raw = client.get(name);
    return raw == null ? null : new String(raw, StandardCharsets.UTF_8);
  }

  @Override
  public boolean acquirePermit(String name, String owner, int maxPermits, Duration ttl) {
    long ttlMs = ttl.toMillis();
    if (maxPermits <= 0 || ttlMs <= 0) {
      return false;
    }
    long now = clock.instant().toEpochMilli();
    long expires = now + ttlMs;
    RespValue reply = client.eval(
        LUA_SEMAPHORE_ACQUIRE,
        List.of(name),
        List.of(
            Long.toString(now),
            owner,
            Long.toString(expires),
            Long.toString(ttlMs),
            Integer.toString(maxPermits)));
    return RedisClient.asLong(reply) == 1L;
  }

  @Override
  public boolean releasePermit(String name, String owner) {
    RespValue reply = client.eval(LUA_SEMAPHORE_RELEASE, List.of(name), List.of(owner));
    return RedisClient.asLong(reply) > 0;
  }

  @Override
  public boolean refreshPermit(String name, String owner, Duration ttl) {
    long ttlMs = ttl.toMillis();
    if (ttlMs <= 0) {
      return false;
    }
    long now = clock.instant().toEpochMilli();
    long expires = now + ttlMs;
    RespValue reply = client.eval(
        LUA_SEMAPHORE_REFRESH,
        List.of(name),
        List.of(
            Long.toString(now),
            owner,
            Long.toString(expires),
            Long.toString(ttlMs)));
    return RedisClient.asLong(reply) == 1L;
  }

  @Override
  public int activePermits(String name) {
    long now = clock.instant().toEpochMilli();
    RespValue reply =
        client.eval(LUA_SEMAPHORE_ACTIVE, List.of(name), List.of(Long.toString(now)));
    return (int) RedisClient.asLong(reply);
  }

  @Override
  public void forceReleaseSemaphore(String name) {
    client.del(name);
  }
}
