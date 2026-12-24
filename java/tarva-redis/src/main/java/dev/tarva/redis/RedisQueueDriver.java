package dev.tarva.redis;

import dev.tarva.json.Json;
import dev.tarva.queue.FailedJob;
import dev.tarva.queue.QueueDriver;
import dev.tarva.queue.QueuedJob;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/// Redis/Valkey-backed [QueueDriver] using atomic Lua scripts over per-queue Lists, Sorted Sets
/// (delayed and reserved queues), and Hashes on Tarva's virtual-thread [RedisClient].
public final class RedisQueueDriver implements QueueDriver {

  public static final String DEFAULT_PREFIX = "queues:";

  private static final String LUA_PUSH = """
      redis.call('HSET', KEYS[1], ARGV[1], ARGV[2])
      redis.call('HSET', KEYS[2], ARGV[1], '0')
      redis.call('HSET', KEYS[3], ARGV[1], '0')
      if tonumber(ARGV[3]) <= tonumber(ARGV[4]) then
        redis.call('RPUSH', KEYS[4], ARGV[1])
      else
        redis.call('ZADD', KEYS[5], ARGV[3], ARGV[1])
      end
      return 1
      """;

  private static final String LUA_POP = """
      local delayed = redis.call('ZRANGEBYSCORE', KEYS[5], '-inf', ARGV[1], 'LIMIT', 0, 100)
      if #delayed > 0 then
        for _, id in ipairs(delayed) do
          redis.call('ZREM', KEYS[5], id)
          redis.call('RPUSH', KEYS[4], id)
        end
      end
      local expired = redis.call('ZRANGEBYSCORE', KEYS[6], '-inf', ARGV[1], 'LIMIT', 0, 100)
      if #expired > 0 then
        for _, id in ipairs(expired) do
          redis.call('ZREM', KEYS[6], id)
          redis.call('RPUSH', KEYS[4], id)
        end
      end
      while true do
        local id = redis.call('LPOP', KEYS[4])
        if not id then
          return nil
        end
        local data = redis.call('HGET', KEYS[1], id)
        if data then
          local attempts = redis.call('HINCRBY', KEYS[2], id, 1)
          local exceptions = redis.call('HGET', KEYS[3], id) or '0'
          redis.call('ZADD', KEYS[6], ARGV[2], id)
          return {data, tostring(attempts), tostring(exceptions)}
        end
        redis.call('HDEL', KEYS[2], id)
        redis.call('HDEL', KEYS[3], id)
      end
      """;

  private static final String LUA_DELETE = """
      local current = tonumber(redis.call('HGET', KEYS[2], ARGV[1]) or '-1')
      if current ~= tonumber(ARGV[2]) then
        return 0
      end
      redis.call('ZREM', KEYS[4], ARGV[1])
      redis.call('ZREM', KEYS[5], ARGV[1])
      redis.call('HDEL', KEYS[1], ARGV[1])
      redis.call('HDEL', KEYS[2], ARGV[1])
      redis.call('HDEL', KEYS[3], ARGV[1])
      return 1
      """;

  private static final String LUA_RELEASE = """
      local current = tonumber(redis.call('HGET', KEYS[6], ARGV[1]) or '-1')
      if current ~= tonumber(ARGV[6]) then
        return 0
      end
      redis.call('ZREM', KEYS[5], ARGV[1])
      redis.call('HSET', KEYS[1], ARGV[1], ARGV[2])
      redis.call('HSET', KEYS[2], ARGV[1], ARGV[3])
      if tonumber(ARGV[4]) <= tonumber(ARGV[5]) then
        redis.call('RPUSH', KEYS[3], ARGV[1])
      else
        redis.call('ZADD', KEYS[4], ARGV[4], ARGV[1])
      end
      return 1
      """;

  private static final String LUA_RECORD_FAILED = """
      redis.call('HSET', KEYS[1], ARGV[1], ARGV[2])
      redis.call('LPUSH', KEYS[2], ARGV[1])
      return 1
      """;

  private static final String LUA_TAKE_FAILED = """
      local data = redis.call('HGET', KEYS[2], ARGV[1])
      if not data then
        return nil
      end
      redis.call('HDEL', KEYS[2], ARGV[1])
      redis.call('LREM', KEYS[1], 0, ARGV[1])
      return data
      """;

  private static final String LUA_SIZE = """
      return redis.call('LLEN', KEYS[1])
           + redis.call('ZCARD', KEYS[2])
           + redis.call('ZCARD', KEYS[3])
      """;

  private static final String LUA_FAILED_LIST = """
      local ids = redis.call('LRANGE', KEYS[1], 0, -1)
      local out = {}
      for _, id in ipairs(ids) do
        local data = redis.call('HGET', KEYS[2], id)
        if data then
          out[#out + 1] = data
        end
      end
      return out
      """;

  private static final String LUA_FORGET_FAILED = """
      local removed = redis.call('HDEL', KEYS[2], ARGV[1])
      redis.call('LREM', KEYS[1], 0, ARGV[1])
      return removed
      """;

  private static final String LUA_FLUSH_FAILED = """
      local count = redis.call('HLEN', KEYS[2])
      redis.call('DEL', KEYS[1], KEYS[2])
      return count
      """;

  private final RedisClient client;
  private final InstantSource clock;
  private final String prefix;

  public RedisQueueDriver(RedisClient client, InstantSource clock) {
    this(client, clock, DEFAULT_PREFIX);
  }

  public RedisQueueDriver(RedisClient client, InstantSource clock, String prefix) {
    this.client = client;
    this.clock = clock;
    this.prefix = prefix;
  }

  @Override
  public String driverName() {
    return "redis";
  }

  @Override
  public String push(
      String queue,
      String jobName,
      String payloadJson,
      Instant availableAt,
      @Nullable Instant retryUntil) {
    String id = UUID.randomUUID().toString();
    long nowMs = clock.instant().toEpochMilli();
    long availableAtMs = availableAt.toEpochMilli();
    Long retryUntilMs = retryUntil == null ? null : retryUntil.toEpochMilli();
    RedisQueuedEnvelope envelope =
        new RedisQueuedEnvelope(
            id, queue, jobName, payloadJson, nowMs, availableAtMs, retryUntilMs);
    String json = Json.string(envelope);
    client.eval(
        LUA_PUSH,
        List.of(
            dataKey(queue),
            attemptsKey(queue),
            exceptionsKey(queue),
            readyKey(queue),
            delayedKey(queue)),
        List.of(id, json, Long.toString(availableAtMs), Long.toString(nowMs)));
    return id;
  }

  @Override
  public @Nullable QueuedJob pop(String queue, Duration retryAfter) {
    long nowMs = clock.instant().toEpochMilli();
    long reservedUntilMs = nowMs + retryAfter.toMillis();
    RespValue reply =
        client.eval(
            LUA_POP,
            List.of(
                dataKey(queue),
                attemptsKey(queue),
                exceptionsKey(queue),
                readyKey(queue),
                delayedKey(queue),
                reservedKey(queue)),
            List.of(Long.toString(nowMs), Long.toString(reservedUntilMs)));
    if (reply instanceof RespBulk b && b.value() == null) {
      return null;
    }
    if (reply instanceof RespArray arr) {
      List<RespValue> elems = arr.elements();
      if (elems == null || elems.size() < 3) {
        return null;
      }
      String dataJson = bulkString(elems.get(0));
      int attempts = Integer.parseInt(bulkString(elems.get(1)));
      int exceptions = Integer.parseInt(bulkString(elems.get(2)));
      RedisQueuedEnvelope env =
          Json.read(dataJson.getBytes(StandardCharsets.UTF_8), RedisQueuedEnvelope.class);
      return new QueuedJob(
          env.id(),
          env.queue(),
          env.name(),
          env.payloadJson(),
          attempts,
          exceptions,
          Instant.ofEpochMilli(env.createdAtMs()),
          Instant.ofEpochMilli(env.availableAtMs()),
          env.retryUntilMs() == null ? null : Instant.ofEpochMilli(env.retryUntilMs()));
    }
    return null;
  }

  @Override
  public void delete(QueuedJob job) {
    String q = job.queue();
    client.eval(
        LUA_DELETE,
        List.of(dataKey(q), attemptsKey(q), exceptionsKey(q), reservedKey(q), delayedKey(q)),
        List.of(job.id(), Integer.toString(job.attempts())));
  }

  @Override
  public void release(QueuedJob job, Duration delay, int exceptions) {
    long nowMs = clock.instant().toEpochMilli();
    long availableAtMs = nowMs + delay.toMillis();
    Long retryUntilMs = job.retryUntil() == null ? null : job.retryUntil().toEpochMilli();
    RedisQueuedEnvelope updated =
        new RedisQueuedEnvelope(
            job.id(),
            job.queue(),
            job.name(),
            job.payloadJson(),
            job.createdAt().toEpochMilli(),
            availableAtMs,
            retryUntilMs);
    String q = job.queue();
    client.eval(
        LUA_RELEASE,
        List.of(
            dataKey(q),
            exceptionsKey(q),
            readyKey(q),
            delayedKey(q),
            reservedKey(q),
            attemptsKey(q)),
        List.of(
            job.id(),
            Json.string(updated),
            Integer.toString(exceptions),
            Long.toString(availableAtMs),
            Long.toString(nowMs),
            Integer.toString(job.attempts())));
  }

  @Override
  public void fail(QueuedJob job, Throwable error) {
    String q = job.queue();
    RespValue removed =
        client.eval(
            LUA_DELETE,
            List.of(dataKey(q), attemptsKey(q), exceptionsKey(q), reservedKey(q), delayedKey(q)),
            List.of(job.id(), Integer.toString(job.attempts())));
    if (RedisClient.asLong(removed) == 0L) {
      return;
    }
    recordFailed(
        new FailedJob(
            UUID.randomUUID().toString(),
            driverName(),
            job.queue(),
            job.name(),
            job.payloadJson(),
            FailedJob.formatException(error),
            clock.instant()));
  }

  @Override
  public void recordFailed(FailedJob job) {
    RedisFailedEnvelope failed =
        new RedisFailedEnvelope(
            job.uuid(),
            job.connection(),
            job.queue(),
            job.name(),
            job.payloadJson(),
            job.exception(),
            job.failedAt().toEpochMilli());
    client.eval(
        LUA_RECORD_FAILED,
        List.of(failedDataKey(), failedIdsKey()),
        List.of(job.uuid(), Json.string(failed)));
  }

  @Override
  public long size(String queue) {
    RespValue reply =
        client.eval(
            LUA_SIZE,
            List.of(readyKey(queue), delayedKey(queue), reservedKey(queue)),
            List.of());
    return RedisClient.asLong(reply);
  }

  @Override
  public void clear(String queue) {
    client.del(
        dataKey(queue),
        attemptsKey(queue),
        exceptionsKey(queue),
        readyKey(queue),
        delayedKey(queue),
        reservedKey(queue));
  }

  @Override
  public List<FailedJob> failedJobs() {
    RespValue reply =
        client.eval(LUA_FAILED_LIST, List.of(failedIdsKey(), failedDataKey()), List.of());
    if (!(reply instanceof RespArray arr) || arr.elements() == null) {
      return List.of();
    }
    List<FailedJob> out = new ArrayList<>(arr.elements().size());
    for (RespValue item : arr.elements()) {
      String json = bulkString(item);
      RedisFailedEnvelope env =
          Json.read(json.getBytes(StandardCharsets.UTF_8), RedisFailedEnvelope.class);
      out.add(env.toFailedJob());
    }
    return List.copyOf(out);
  }

  @Override
  public @Nullable FailedJob findFailed(String uuid) {
    RespValue reply = client.command("HGET", failedDataKey(), uuid);
    if (reply instanceof RespBulk b && b.value() != null) {
      RedisFailedEnvelope env = Json.read(b.value(), RedisFailedEnvelope.class);
      return env.toFailedJob();
    }
    return null;
  }

  @Override
  public boolean retryFailed(String uuid) {
    RespValue taken =
        client.eval(LUA_TAKE_FAILED, List.of(failedIdsKey(), failedDataKey()), List.of(uuid));
    if (!(taken instanceof RespBulk b) || b.value() == null) {
      return false;
    }
    RedisFailedEnvelope env = Json.read(b.value(), RedisFailedEnvelope.class);
    FailedJob failed = env.toFailedJob();
    try {
      push(failed.queue(), failed.name(), failed.payloadJson(), clock.instant(), null);
      return true;
    } catch (RuntimeException e) {
      // Restore the failed job record so a transient push error cannot lose it
      client.eval(
          LUA_RECORD_FAILED,
          List.of(failedDataKey(), failedIdsKey()),
          List.of(uuid, new String(b.value(), StandardCharsets.UTF_8)));
      throw e;
    }
  }

  @Override
  public boolean forgetFailed(String uuid) {
    RespValue reply =
        client.eval(LUA_FORGET_FAILED, List.of(failedIdsKey(), failedDataKey()), List.of(uuid));
    return RedisClient.asLong(reply) > 0;
  }

  @Override
  public long flushFailed() {
    RespValue reply =
        client.eval(LUA_FLUSH_FAILED, List.of(failedIdsKey(), failedDataKey()), List.of());
    return RedisClient.asLong(reply);
  }

  private String queueTag(String queue) {
    return prefix + "{" + queue + "}";
  }

  private String dataKey(String queue) {
    return queueTag(queue) + ":data";
  }

  private String attemptsKey(String queue) {
    return queueTag(queue) + ":attempts";
  }

  private String exceptionsKey(String queue) {
    return queueTag(queue) + ":exceptions";
  }

  private String readyKey(String queue) {
    return queueTag(queue) + ":ready";
  }

  private String delayedKey(String queue) {
    return queueTag(queue) + ":delayed";
  }

  private String reservedKey(String queue) {
    return queueTag(queue) + ":reserved";
  }

  private String failedDataKey() {
    return prefix + "{failed}:data";
  }

  private String failedIdsKey() {
    return prefix + "{failed}:ids";
  }

  private static String bulkString(RespValue value) {
    if (value instanceof RespBulk b && b.asString() != null) {
      return b.asString();
    }
    throw new RedisException("expected Redis bulk string reply, got " + value);
  }
}
