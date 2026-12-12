package io.belac.larajava.redis;

import io.belac.larajava.foundation.BootContext;
import io.belac.larajava.foundation.ServiceKey;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jspecify.annotations.Nullable;

/// Virtual-thread-native pooled RESP2 client for Redis and Valkey. Opens connections lazily with
/// zero background platform threads and zero third-party dependencies.
public final class RedisClient implements AutoCloseable {

  public static final ServiceKey<RedisClient> KEY = ServiceKey.create("redis");

  private static final byte[] CMD_PING = bytes("PING");
  private static final byte[] CMD_GET = bytes("GET");
  private static final byte[] CMD_SET = bytes("SET");
  private static final byte[] CMD_DEL = bytes("DEL");
  private static final byte[] CMD_PEXPIRE = bytes("PEXPIRE");
  private static final byte[] CMD_INCRBY = bytes("INCRBY");
  private static final byte[] CMD_FLUSHDB = bytes("FLUSHDB");
  private static final byte[] CMD_EVAL = bytes("EVAL");
  private static final byte[] ARG_PX = bytes("PX");
  private static final byte[] ARG_NX = bytes("NX");

  private final RedisConfig config;
  private final ArrayBlockingQueue<RedisConnection> pool;
  private final AtomicBoolean closed = new AtomicBoolean();

  private RedisClient(RedisConfig config) {
    this.config = config;
    this.pool = new ArrayBlockingQueue<>(config.poolSize());
  }

  /// Boots the application's default [RedisClient] from config and registers shutdown cleanup.
  public static RedisClient boot(BootContext ctx) {
    RedisClient client = connect(RedisConfig.from(ctx.config()));
    ctx.onClose(client::close);
    return client;
  }

  public static RedisClient connect(RedisConfig config) {
    return new RedisClient(config);
  }

  public RedisConfig config() {
    return config;
  }

  public String ping() {
    RespValue reply = execute(CMD_PING);
    return switch (reply) {
      case RespSimple s -> s.value();
      case RespBulk b -> b.asString() == null ? "" : b.asString();
      default -> throw new RedisException("unexpected PING reply: " + reply);
    };
  }

  public @Nullable byte[] get(String key) {
    RespValue reply = execute(CMD_GET, bytes(key));
    return RedisConnection.asBytes(reply);
  }

  public void set(String key, byte[] value) {
    execute(CMD_SET, bytes(key), value);
  }

  public void setPx(String key, byte[] value, long ttlMs) {
    execute(CMD_SET, bytes(key), value, ARG_PX, bytes(Long.toString(ttlMs)));
  }

  public boolean setNxPx(String key, byte[] value, long ttlMs) {
    RespValue reply =
        execute(CMD_SET, bytes(key), value, ARG_NX, ARG_PX, bytes(Long.toString(ttlMs)));
    return reply instanceof RespSimple s && "OK".equals(s.value());
  }

  public boolean pexpire(String key, long ttlMs) {
    return asLong(execute(CMD_PEXPIRE, bytes(key), bytes(Long.toString(ttlMs)))) == 1L;
  }

  public long del(String... keys) {
    if (keys.length == 0) {
      return 0L;
    }
    byte[][] parts = new byte[keys.length + 1][];
    parts[0] = CMD_DEL;
    for (int i = 0; i < keys.length; i++) {
      parts[i + 1] = bytes(keys[i]);
    }
    return asLong(execute(parts));
  }

  public long incrBy(String key, long by) {
    return asLong(execute(CMD_INCRBY, bytes(key), bytes(Long.toString(by))));
  }

  public void flushDb() {
    execute(CMD_FLUSHDB);
  }

  public RespValue eval(String script, List<String> keys, List<String> args) {
    byte[][] parts = new byte[3 + keys.size() + args.size()][];
    parts[0] = CMD_EVAL;
    parts[1] = bytes(script);
    parts[2] = bytes(Integer.toString(keys.size()));
    int idx = 3;
    for (String k : keys) {
      parts[idx++] = bytes(k);
    }
    for (String a : args) {
      parts[idx++] = bytes(a);
    }
    return execute(parts);
  }

  public RespValue command(String cmd, String... args) {
    byte[][] parts = new byte[1 + args.length][];
    parts[0] = bytes(cmd);
    for (int i = 0; i < args.length; i++) {
      parts[i + 1] = bytes(args[i]);
    }
    return execute(parts);
  }

  public RespValue execute(byte[]... parts) {
    if (closed.get()) {
      throw new RedisException("redis client is closed");
    }
    RedisConnection pooled = pool.poll();
    if (pooled != null && !pooled.isClosed()) {
      try {
        RespValue reply = pooled.send(parts);
        release(pooled);
        return unwrap(reply);
      } catch (IOException stale) {
        pooled.close();
        // Fall through to retry once on a fresh connection.
      }
    }
    RedisConnection fresh = null;
    try {
      fresh = RedisConnection.open(config);
      RespValue reply = fresh.send(parts);
      release(fresh);
      return unwrap(reply);
    } catch (IOException e) {
      if (fresh != null) {
        fresh.close();
      }
      throw new RedisException(
          "redis command failed against " + config.host() + ":" + config.port(), e);
    }
  }

  private void release(RedisConnection conn) {
    if (closed.get() || conn.isClosed() || !pool.offer(conn)) {
      conn.close();
    }
  }

  private static RespValue unwrap(RespValue reply) {
    if (reply instanceof RespError err) {
      throw new RedisException(err.message());
    }
    return reply;
  }

  static long asLong(RespValue reply) {
    if (reply instanceof RespInteger i) {
      return i.value();
    }
    throw new RedisException("expected Redis integer reply, got " + reply);
  }

  private static byte[] bytes(String s) {
    return s.getBytes(StandardCharsets.UTF_8);
  }

  @Override
  public void close() {
    if (closed.compareAndSet(false, true)) {
      RedisConnection conn;
      while ((conn = pool.poll()) != null) {
        conn.close();
      }
    }
  }
}
