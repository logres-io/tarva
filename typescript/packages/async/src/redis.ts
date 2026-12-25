import { randomUUID } from "node:crypto";
import net from "node:net";
import tls from "node:tls";
import { Current } from "@tarvajs/core";
import {
  TooManyAttemptsException,
  type CacheLock,
  type CacheStore,
  type RateLimitQuota,
  type RateLimitStore,
  type SemaphorePermit,
} from "./cache.js";
import type { BroadcastEvent, BroadcastManager } from "./events.js";
import {
  retryEnvelope,
  type FailedJobRecord,
  type QueueDriver,
  type QueuedJobEnvelope,
} from "./queue.js";

export type RedisReply = string | number | null | RedisReply[];

export interface RedisOptions {
  readonly host?: string;
  readonly port?: number;
  readonly username?: string;
  readonly password?: string;
  readonly db?: number;
  readonly tls?: boolean;
  readonly keyPrefix?: string;
  readonly connectTimeoutMs?: number;
}

export function parseRedisUrl(url: string): RedisOptions {
  const parsed = new URL(url);
  const useTls = parsed.protocol === "rediss:";
  const dbPath = parsed.pathname.replace(/^\/+/, "");
  const db = dbPath ? Number.parseInt(dbPath, 10) : 0;
  return {
    host: parsed.hostname || "127.0.0.1",
    port: parsed.port ? Number.parseInt(parsed.port, 10) : 6379,
    username: parsed.username ? decodeURIComponent(parsed.username) : undefined,
    password: parsed.password ? decodeURIComponent(parsed.password) : undefined,
    db: Number.isFinite(db) ? db : 0,
    tls: useTls,
  };
}

function encodeRespCommand(args: readonly (string | number | Uint8Array)[]): Buffer {
  const chunks: Buffer[] = [Buffer.from(`*${args.length}\r\n`, "utf8")];
  for (const arg of args) {
    const buf =
      arg instanceof Uint8Array
        ? Buffer.from(arg)
        : Buffer.from(String(arg), "utf8");
    chunks.push(Buffer.from(`$${buf.length}\r\n`, "utf8"), buf, Buffer.from("\r\n", "utf8"));
  }
  return Buffer.concat(chunks);
}

interface ParseResult {
  readonly value: RedisReply;
  readonly isError: boolean;
  readonly nextOffset: number;
}

function findCrlf(buf: Buffer, start: number): number {
  for (let i = start; i < buf.length - 1; i++) {
    if (buf[i] === 13 && buf[i + 1] === 10) return i;
  }
  return -1;
}

function tryParseResp(buf: Buffer, offset = 0): ParseResult | undefined {
  if (offset >= buf.length) return undefined;
  const prefix = buf[offset];
  const lineEnd = findCrlf(buf, offset + 1);
  if (lineEnd === -1) return undefined;
  const line = buf.subarray(offset + 1, lineEnd).toString("utf8");

  if (prefix === 43 /* + */) {
    return { value: line, isError: false, nextOffset: lineEnd + 2 };
  }
  if (prefix === 45 /* - */) {
    return { value: line, isError: true, nextOffset: lineEnd + 2 };
  }
  if (prefix === 58 /* : */) {
    return { value: Number(line), isError: false, nextOffset: lineEnd + 2 };
  }
  if (prefix === 36 /* $ */) {
    const len = Number.parseInt(line, 10);
    if (len < 0) {
      return { value: null, isError: false, nextOffset: lineEnd + 2 };
    }
    const dataStart = lineEnd + 2;
    const dataEnd = dataStart + len;
    if (buf.length < dataEnd + 2) return undefined;
    return {
      value: buf.subarray(dataStart, dataEnd).toString("utf8"),
      isError: false,
      nextOffset: dataEnd + 2,
    };
  }
  if (prefix === 42 /* * */) {
    const count = Number.parseInt(line, 10);
    if (count < 0) {
      return { value: null, isError: false, nextOffset: lineEnd + 2 };
    }
    const items: RedisReply[] = [];
    let cur = lineEnd + 2;
    for (let i = 0; i < count; i++) {
      const item = tryParseResp(buf, cur);
      if (!item) return undefined;
      if (item.isError) {
        return { value: item.value, isError: true, nextOffset: item.nextOffset };
      }
      items.push(item.value);
      cur = item.nextOffset;
    }
    return { value: items, isError: false, nextOffset: cur };
  }
  throw new Error(`Unexpected RESP2 prefix byte: ${prefix}`);
}

interface PendingCommand {
  resolve(value: RedisReply): void;
  reject(err: Error): void;
}

/**
 * Zero-dependency RESP2 Redis / Valkey client built on `node:net` and `node:tls`.
 * Works identically on Node.js, Bun, and Bun AOT binaries.
 */
export class RedisClient {
  private readonly opts: Required<Omit<RedisOptions, "username" | "password">> & {
    readonly username?: string;
    readonly password?: string;
  };
  private socket: net.Socket | null = null;
  private connecting: Promise<void> | null = null;
  private readBuf: Buffer = Buffer.alloc(0);
  private readonly pending: PendingCommand[] = [];
  private closed = false;

  constructor(urlOrOpts: string | RedisOptions = "redis://127.0.0.1:6379/0") {
    const o = typeof urlOrOpts === "string" ? parseRedisUrl(urlOrOpts) : urlOrOpts;
    this.opts = {
      host: o.host ?? "127.0.0.1",
      port: o.port ?? 6379,
      username: o.username,
      password: o.password,
      db: o.db ?? 0,
      tls: o.tls ?? false,
      keyPrefix: o.keyPrefix ?? "",
      connectTimeoutMs: o.connectTimeoutMs ?? 5000,
    };
  }

  get prefix(): string {
    return this.opts.keyPrefix;
  }

  private prefixed(key: string): string {
    return this.opts.keyPrefix ? `${this.opts.keyPrefix}${key}` : key;
  }

  private async ensureConnected(): Promise<void> {
    if (this.closed) throw new Error("RedisClient is closed");
    if (this.socket && !this.socket.destroyed) return;
    if (this.connecting) return this.connecting;

    this.connecting = new Promise<void>((resolve, reject) => {
      const sock = this.opts.tls
        ? tls.connect({
            host: this.opts.host,
            port: this.opts.port,
            servername: this.opts.host,
          })
        : net.createConnection({ host: this.opts.host, port: this.opts.port });

      const timer = setTimeout(() => {
        sock.destroy(new Error(`Redis connect timeout (${this.opts.host}:${this.opts.port})`));
      }, this.opts.connectTimeoutMs);

      const onError = (err: Error) => {
        clearTimeout(timer);
        reject(err);
      };

      sock.once("error", onError);
      sock.once(this.opts.tls ? "secureConnect" : "connect", () => {
        clearTimeout(timer);
        sock.off("error", onError);
        sock.setNoDelay(true);
        this.socket = sock;
        this.readBuf = Buffer.alloc(0);

        sock.on("data", (chunk: Buffer) => {
          this.readBuf = this.readBuf.length === 0 ? chunk : Buffer.concat([this.readBuf, chunk]);
          this.drainReplies();
        });
        sock.on("error", (err: Error) => this.failAll(err));
        sock.on("close", () => {
          this.socket = null;
          this.failAll(new Error("Redis connection closed"));
        });
        resolve();
      });
    })
      .then(async () => {
        if (this.opts.password) {
          const authArgs = this.opts.username
            ? ["AUTH", this.opts.username, this.opts.password]
            : ["AUTH", this.opts.password];
          await this.rawCommand(authArgs);
        }
        if (this.opts.db > 0) {
          await this.rawCommand(["SELECT", this.opts.db]);
        }
      })
      .finally(() => {
        this.connecting = null;
      });

    return this.connecting;
  }

  private drainReplies(): void {
    while (this.pending.length > 0) {
      const parsed = tryParseResp(this.readBuf, 0);
      if (!parsed) break;
      this.readBuf = this.readBuf.subarray(parsed.nextOffset);
      const next = this.pending.shift()!;
      if (parsed.isError) {
        next.reject(new Error(`Redis error: ${String(parsed.value)}`));
      } else {
        next.resolve(parsed.value);
      }
    }
  }

  private failAll(err: Error): void {
    while (this.pending.length > 0) {
      this.pending.shift()!.reject(err);
    }
  }

  private rawCommand(args: readonly (string | number | Uint8Array)[]): Promise<RedisReply> {
    return new Promise<RedisReply>((resolve, reject) => {
      if (!this.socket || this.socket.destroyed) {
        reject(new Error("Redis socket is not connected"));
        return;
      }
      this.pending.push({ resolve, reject });
      this.socket.write(encodeRespCommand(args));
    });
  }

  async command(...args: (string | number | Uint8Array)[]): Promise<RedisReply> {
    await this.ensureConnected();
    return this.rawCommand(args);
  }

  async ping(): Promise<string> {
    return String(await this.command("PING"));
  }

  async get(key: string): Promise<string | null> {
    const res = await this.command("GET", this.prefixed(key));
    return res === null ? null : String(res);
  }

  async set(
    key: string,
    value: string,
    opts?: { px?: number; ex?: number; nx?: boolean; xx?: boolean },
  ): Promise<boolean> {
    const args: (string | number)[] = ["SET", this.prefixed(key), value];
    if (opts?.px !== undefined) args.push("PX", Math.max(1, Math.floor(opts.px)));
    else if (opts?.ex !== undefined) args.push("EX", Math.max(1, Math.floor(opts.ex)));
    if (opts?.nx) args.push("NX");
    else if (opts?.xx) args.push("XX");
    const res = await this.command(...args);
    return res === "OK";
  }

  async del(...keys: string[]): Promise<number> {
    if (keys.length === 0) return 0;
    return Number(await this.command("DEL", ...keys.map((k) => this.prefixed(k))));
  }

  async exists(key: string): Promise<boolean> {
    return Number(await this.command("EXISTS", this.prefixed(key))) > 0;
  }

  async incrBy(key: string, by = 1): Promise<number> {
    return Number(await this.command("INCRBY", this.prefixed(key), by));
  }

  async pexpire(key: string, ms: number): Promise<boolean> {
    return Number(await this.command("PEXPIRE", this.prefixed(key), Math.max(1, Math.floor(ms)))) === 1;
  }

  async pttl(key: string): Promise<number> {
    return Number(await this.command("PTTL", this.prefixed(key)));
  }

  async flushDb(): Promise<void> {
    await this.command("FLUSHDB");
  }

  async eval(
    script: string,
    keys: readonly string[],
    args: readonly (string | number)[],
  ): Promise<RedisReply> {
    return this.command(
      "EVAL",
      script,
      keys.length,
      ...keys.map((k) => this.prefixed(k)),
      ...args,
    );
  }

  async lpush(key: string, ...values: string[]): Promise<number> {
    return Number(await this.command("LPUSH", this.prefixed(key), ...values));
  }

  async rpush(key: string, ...values: string[]): Promise<number> {
    return Number(await this.command("RPUSH", this.prefixed(key), ...values));
  }

  async lpop(key: string): Promise<string | null> {
    const res = await this.command("LPOP", this.prefixed(key));
    return res === null ? null : String(res);
  }

  async rpop(key: string): Promise<string | null> {
    const res = await this.command("RPOP", this.prefixed(key));
    return res === null ? null : String(res);
  }

  async llen(key: string): Promise<number> {
    return Number(await this.command("LLEN", this.prefixed(key)));
  }

  async zadd(key: string, score: number, member: string): Promise<number> {
    return Number(await this.command("ZADD", this.prefixed(key), score, member));
  }

  async zcard(key: string): Promise<number> {
    return Number(await this.command("ZCARD", this.prefixed(key)));
  }

  async hset(key: string, field: string, value: string): Promise<number> {
    return Number(await this.command("HSET", this.prefixed(key), field, value));
  }

  async hget(key: string, field: string): Promise<string | null> {
    const res = await this.command("HGET", this.prefixed(key), field);
    return res === null ? null : String(res);
  }

  async hdel(key: string, ...fields: string[]): Promise<number> {
    if (fields.length === 0) return 0;
    return Number(await this.command("HDEL", this.prefixed(key), ...fields));
  }

  async hgetall(key: string): Promise<Record<string, string>> {
    const res = await this.command("HGETALL", this.prefixed(key));
    const out: Record<string, string> = {};
    if (Array.isArray(res)) {
      for (let i = 0; i + 1 < res.length; i += 2) {
        out[String(res[i])] = String(res[i + 1]);
      }
    }
    return out;
  }

  async publish(channel: string, message: string): Promise<number> {
    return Number(await this.command("PUBLISH", this.prefixed(channel), message));
  }

  /**
   * Opens a dedicated subscriber connection for a Redis Pub/Sub channel.
   * Returns an unsubscribe handle that cleanly closes the subscriber socket.
   */
  async subscribe(
    channel: string,
    onMessage: (message: string, channel: string) => void,
  ): Promise<{ unsubscribe(): Promise<void> }> {
    const fullChannel = this.prefixed(channel);
    const sock = this.opts.tls
      ? tls.connect({
          host: this.opts.host,
          port: this.opts.port,
          servername: this.opts.host,
        })
      : net.createConnection({ host: this.opts.host, port: this.opts.port });

    let buf: Buffer = Buffer.alloc(0);

    await new Promise<void>((resolve, reject) => {
      sock.once("error", reject);
      sock.once(this.opts.tls ? "secureConnect" : "connect", () => {
        sock.off("error", reject);
        if (this.opts.password) {
          const authArgs = this.opts.username
            ? ["AUTH", this.opts.username, this.opts.password]
            : ["AUTH", this.opts.password];
          sock.write(encodeRespCommand(authArgs));
        }
        sock.write(encodeRespCommand(["SUBSCRIBE", fullChannel]));

        const onData = (chunk: Buffer) => {
          buf = buf.length === 0 ? chunk : Buffer.concat([buf, chunk]);
          while (true) {
            const parsed = tryParseResp(buf, 0);
            if (!parsed) break;
            buf = buf.subarray(parsed.nextOffset);
            if (Array.isArray(parsed.value)) {
              const kind = String(parsed.value[0]);
              if (kind === "subscribe") {
                resolve();
              } else if (kind === "message") {
                onMessage(String(parsed.value[2]), String(parsed.value[1]));
              }
            }
          }
        };
        sock.on("data", onData);
      });
    });

    return {
      async unsubscribe(): Promise<void> {
        if (!sock.destroyed) {
          sock.write(encodeRespCommand(["UNSUBSCRIBE", fullChannel]));
          sock.end();
          sock.destroy();
        }
      },
    };
  }

  async close(): Promise<void> {
    this.closed = true;
    if (this.socket && !this.socket.destroyed) {
      try {
        this.socket.end();
      } finally {
        this.socket.destroy();
        this.socket = null;
      }
    }
  }
}

const RELEASE_LOCK_LUA = `
if redis.call("GET", KEYS[1]) == ARGV[1] then
  return redis.call("DEL", KEYS[1])
else
  return 0
end
`;

const SEMAPHORE_ACQUIRE_LUA = `
redis.call("ZREMRANGEBYSCORE", KEYS[1], "-inf", tonumber(ARGV[1]))
if redis.call("ZCARD", KEYS[1]) < tonumber(ARGV[2]) then
  redis.call("ZADD", KEYS[1], tonumber(ARGV[3]), ARGV[4])
  redis.call("PEXPIRE", KEYS[1], tonumber(ARGV[5]))
  return 1
end
return 0
`;

const SEMAPHORE_RELEASE_LUA = `
return redis.call("ZREM", KEYS[1], ARGV[1])
`;

export type { SemaphorePermit };

/**
 * Redis-backed CacheStore with atomic Lua owner-checked locks and ZSET counting semaphores.
 */
export class RedisCacheStore implements CacheStore {
  constructor(
    private readonly redis: RedisClient,
    private readonly namespace = "cache:",
  ) {}

  private k(key: string): string {
    return `${this.namespace}${key}`;
  }

  async get<T = unknown>(key: string): Promise<T | undefined> {
    const raw = await this.redis.get(this.k(key));
    if (raw === null) return undefined;
    return JSON.parse(raw) as T;
  }

  async put(key: string, value: unknown, ttlSeconds?: number): Promise<void> {
    const serialized = JSON.stringify(value);
    if (ttlSeconds !== undefined) {
      await this.redis.set(this.k(key), serialized, { px: ttlSeconds * 1000 });
    } else {
      await this.redis.set(this.k(key), serialized);
    }
  }

  async add(key: string, value: unknown, ttlSeconds?: number): Promise<boolean> {
    const serialized = JSON.stringify(value);
    if (ttlSeconds !== undefined) {
      return this.redis.set(this.k(key), serialized, { nx: true, px: ttlSeconds * 1000 });
    }
    return this.redis.set(this.k(key), serialized, { nx: true });
  }

  async touch(key: string, ttlSeconds: number): Promise<boolean> {
    return this.redis.pexpire(this.k(key), ttlSeconds * 1000);
  }

  async has(key: string): Promise<boolean> {
    return this.redis.exists(this.k(key));
  }

  async forget(key: string): Promise<boolean> {
    return (await this.redis.del(this.k(key))) > 0;
  }

  async increment(key: string, by = 1, ttlSeconds?: number): Promise<number> {
    const full = this.k(key);
    const next = await this.redis.incrBy(full, by);
    if (ttlSeconds !== undefined && next === by) {
      await this.redis.pexpire(full, ttlSeconds * 1000);
    }
    return next;
  }

  async decrement(key: string, by = 1, ttlSeconds?: number): Promise<number> {
    return this.increment(key, -by, ttlSeconds);
  }

  async prune(): Promise<number> {
    // Redis expires keys natively via TTL
    return 0;
  }

  async remember<T>(key: string, ttlSeconds: number, compute: () => T | Promise<T>): Promise<T> {
    const existing = await this.get<T>(key);
    if (existing !== undefined) return existing;
    const computed = await compute();
    await this.put(key, computed, ttlSeconds);
    return computed;
  }

  async acquireLock(key: string, ttlSeconds: number, owner = randomUUID()): Promise<CacheLock | undefined> {
    const lockKey = `${this.namespace}lock:${key}`;
    const ok = await this.redis.set(lockKey, owner, { nx: true, px: ttlSeconds * 1000 });
    if (!ok) return undefined;
    return {
      key,
      owner,
      release: async () => {
        const res = await this.redis.eval(RELEASE_LOCK_LUA, [lockKey], [owner]);
        return Number(res) === 1;
      },
    };
  }

  /** Atomic distributed counting semaphore via Redis ZSET Lua script. */
  async acquireSemaphore(
    key: string,
    maxConcurrent: number,
    leaseSeconds: number,
    token = randomUUID(),
  ): Promise<SemaphorePermit | undefined> {
    const semKey = `${this.namespace}sem:${key}`;
    const now = Current.hasApp() ? Current.app().clock.now().getTime() : Date.now();
    const leaseMs = leaseSeconds * 1000;
    const expiresAt = now + leaseMs;
    const ok = Number(
      await this.redis.eval(
        SEMAPHORE_ACQUIRE_LUA,
        [semKey],
        [now, maxConcurrent, expiresAt, token, Math.max(leaseMs * 2, 60_000)],
      ),
    );
    if (ok !== 1) return undefined;
    return {
      key,
      token,
      release: async () => {
        const removed = Number(await this.redis.eval(SEMAPHORE_RELEASE_LUA, [semKey], [token]));
        return removed > 0;
      },
    };
  }

  async flush(): Promise<void> {
    const escapedPrefix = `${this.redis.prefix}${this.namespace}`.replace(/[\\*?[\]]/g, "\\$&");
    const pattern = `${escapedPrefix}*`;
    let cursor = "0";
    do {
      const reply = await this.redis.command("SCAN", cursor, "MATCH", pattern, "COUNT", 100);
      if (!Array.isArray(reply) || reply.length < 2) break;
      cursor = String(reply[0]);
      const rawKeys = Array.isArray(reply[1]) ? reply[1].map((k) => String(k)) : [];
      if (rawKeys.length > 0) {
        await this.redis.command("DEL", ...rawKeys);
      }
    } while (cursor !== "0");
  }
}

const REDIS_QUEUE_PUSH_LUA = `
redis.call("HSET", KEYS[1], ARGV[1], ARGV[2])
redis.call("HSET", KEYS[2], ARGV[1], ARGV[3])
if tonumber(ARGV[4]) <= tonumber(ARGV[5]) then
  redis.call("RPUSH", KEYS[3], ARGV[1])
else
  redis.call("ZADD", KEYS[4], ARGV[4], ARGV[1])
end
return 1
`;

const REDIS_QUEUE_POP_LUA = `
local now = tonumber(ARGV[1])
local reservedUntil = tonumber(ARGV[2])
local due = redis.call("ZRANGEBYSCORE", KEYS[4], "-inf", now, "LIMIT", 0, 100)
for i = 1, #due do
  redis.call("ZREM", KEYS[4], due[i])
  redis.call("RPUSH", KEYS[3], due[i])
end
local expired = redis.call("ZRANGEBYSCORE", KEYS[5], "-inf", now, "LIMIT", 0, 100)
for i = 1, #expired do
  redis.call("ZREM", KEYS[5], expired[i])
  redis.call("RPUSH", KEYS[3], expired[i])
end
while true do
  local id = redis.call("LPOP", KEYS[3])
  if not id then return nil end
  local data = redis.call("HGET", KEYS[1], id)
  if data then
    local attempts = redis.call("HINCRBY", KEYS[2], id, 1)
    redis.call("ZADD", KEYS[5], reservedUntil, id)
    return { data, tostring(attempts) }
  end
  redis.call("HDEL", KEYS[2], id)
end
`;

const REDIS_QUEUE_ACK_LUA = `
local current = tonumber(redis.call("HGET", KEYS[2], ARGV[1]) or "-1")
if current ~= tonumber(ARGV[2]) then
  return 0
end
redis.call("ZREM", KEYS[3], ARGV[1])
redis.call("ZREM", KEYS[4], ARGV[1])
redis.call("HDEL", KEYS[1], ARGV[1])
redis.call("HDEL", KEYS[2], ARGV[1])
return 1
`;

const REDIS_QUEUE_RELEASE_LUA = `
local current = tonumber(redis.call("HGET", KEYS[2], ARGV[1]) or "-1")
if current ~= tonumber(ARGV[2]) then
  return 0
end
redis.call("ZREM", KEYS[5], ARGV[1])
redis.call("HSET", KEYS[1], ARGV[1], ARGV[3])
if tonumber(ARGV[4]) <= tonumber(ARGV[5]) then
  redis.call("RPUSH", KEYS[3], ARGV[1])
else
  redis.call("ZADD", KEYS[4], ARGV[4], ARGV[1])
end
return 1
`;

const REDIS_QUEUE_TAKE_FAILED_LUA = `
local data = redis.call("HGET", KEYS[1], ARGV[1])
if not data then return nil end
redis.call("HDEL", KEYS[1], ARGV[1])
return data
`;

/**
 * Redis-backed at-least-once QueueDriver using Redis Cluster hash-tagged keys (`{queue}`),
 * bounded Lua delayed/expired promotion, reservation leases, and attempt-fenced ack/release/fail.
 */
export class RedisQueueDriver implements QueueDriver {
  constructor(
    private readonly redis: RedisClient,
    private readonly namespace = "queues:",
  ) {}

  private tag(queue: string): string {
    return `${this.namespace}{${queue}}`;
  }

  private dataKey(queue: string): string {
    return `${this.tag(queue)}:data`;
  }

  private attemptsKey(queue: string): string {
    return `${this.tag(queue)}:attempts`;
  }

  private readyKey(queue: string): string {
    return `${this.tag(queue)}:ready`;
  }

  private delayedKey(queue: string): string {
    return `${this.tag(queue)}:delayed`;
  }

  private reservedKey(queue: string): string {
    return `${this.tag(queue)}:reserved`;
  }

  private failedKey(): string {
    return `${this.namespace}{failed}:data`;
  }

  async push(envelope: QueuedJobEnvelope): Promise<void> {
    const now = Current.hasApp() ? Current.app().clock.now().getTime() : Date.now();
    await this.redis.eval(
      REDIS_QUEUE_PUSH_LUA,
      [
        this.dataKey(envelope.queue),
        this.attemptsKey(envelope.queue),
        this.readyKey(envelope.queue),
        this.delayedKey(envelope.queue),
      ],
      [envelope.id, JSON.stringify(envelope), envelope.attempts, envelope.availableAt, now],
    );
  }

  async pop(
    queue: string,
    nowMs: number,
    retryAfterMs = 90_000,
  ): Promise<QueuedJobEnvelope | undefined> {
    const reply = await this.redis.eval(
      REDIS_QUEUE_POP_LUA,
      [
        this.dataKey(queue),
        this.attemptsKey(queue),
        this.readyKey(queue),
        this.delayedKey(queue),
        this.reservedKey(queue),
      ],
      [nowMs, nowMs + retryAfterMs],
    );
    if (!Array.isArray(reply) || reply.length < 2) return undefined;
    const parsed = JSON.parse(String(reply[0])) as QueuedJobEnvelope;
    const attempts = Number(reply[1]);
    return { ...parsed, attempts };
  }

  async ack(job: QueuedJobEnvelope): Promise<void> {
    await this.redis.eval(
      REDIS_QUEUE_ACK_LUA,
      [
        this.dataKey(job.queue),
        this.attemptsKey(job.queue),
        this.reservedKey(job.queue),
        this.delayedKey(job.queue),
      ],
      [job.id, job.attempts],
    );
  }

  async release(job: QueuedJobEnvelope, availableAtMs: number): Promise<void> {
    const now = Current.hasApp() ? Current.app().clock.now().getTime() : Date.now();
    const updated: QueuedJobEnvelope = { ...job, availableAt: availableAtMs };
    await this.redis.eval(
      REDIS_QUEUE_RELEASE_LUA,
      [
        this.dataKey(job.queue),
        this.attemptsKey(job.queue),
        this.readyKey(job.queue),
        this.delayedKey(job.queue),
        this.reservedKey(job.queue),
      ],
      [job.id, job.attempts, JSON.stringify(updated), availableAtMs, now],
    );
  }

  async fail(job: QueuedJobEnvelope, record: FailedJobRecord): Promise<void> {
    const removed = Number(
      await this.redis.eval(
        REDIS_QUEUE_ACK_LUA,
        [
          this.dataKey(job.queue),
          this.attemptsKey(job.queue),
          this.reservedKey(job.queue),
          this.delayedKey(job.queue),
        ],
        [job.id, job.attempts],
      ),
    );
    if (removed === 0) return;
    await this.redis.hset(this.failedKey(), record.id, JSON.stringify(record));
  }

  async recordFailure(record: FailedJobRecord): Promise<void> {
    await this.redis.hset(this.failedKey(), record.id, JSON.stringify(record));
  }

  async failedJobs(): Promise<readonly FailedJobRecord[]> {
    const all = await this.redis.hgetall(this.failedKey());
    return Object.values(all).map((v) => JSON.parse(v) as FailedJobRecord);
  }

  async retryFailed(id: string): Promise<boolean> {
    const raw = await this.redis.eval(REDIS_QUEUE_TAKE_FAILED_LUA, [this.failedKey()], [id]);
    if (raw === null) return false;
    const rawStr = String(raw);
    try {
      await this.push(retryEnvelope(JSON.parse(rawStr) as FailedJobRecord));
      return true;
    } catch (err) {
      await this.redis.hset(this.failedKey(), id, rawStr);
      throw err;
    }
  }

  async forgetFailed(id: string): Promise<boolean> {
    return (await this.redis.eval(REDIS_QUEUE_TAKE_FAILED_LUA, [this.failedKey()], [id])) !== null;
  }

  async flushFailed(): Promise<number> {
    const all = await this.redis.hgetall(this.failedKey());
    const count = Object.keys(all).length;
    if (count > 0) {
      await this.redis.del(this.failedKey());
    }
    return count;
  }

  async size(queue = "default"): Promise<number> {
    const ready = await this.redis.llen(this.readyKey(queue));
    const delayed = await this.redis.zcard(this.delayedKey(queue));
    const reserved = await this.redis.zcard(this.reservedKey(queue));
    return ready + delayed + reserved;
  }
}

export interface SessionDataLike {
  readonly values: Record<string, unknown>;
  readonly flash: Record<string, unknown>;
  readonly csrfToken: string;
  /** The logged-in user, which `Session` fills in. */
  readonly userId?: string;
}

/** Saves a session and notes it in the set of its user's sessions, which lasts as long as they do. */
const SESSION_WRITE_LUA = `
redis.call('SET', KEYS[1], ARGV[1], 'PX', ARGV[2])
redis.call('SADD', KEYS[2], ARGV[3])
if redis.call('PTTL', KEYS[2]) < tonumber(ARGV[2]) then
  redis.call('PEXPIRE', KEYS[2], ARGV[2])
end
return 1
`;

/** Renews a session, and the set of its user's sessions, which must last at least as long. */
const SESSION_TOUCH_LUA = `
if redis.call('PEXPIRE', KEYS[1], ARGV[1]) == 0 then
  return 0
end
local ok, data = pcall(cjson.decode, redis.call('GET', KEYS[1]))
if ok and type(data) == 'table' and type(data.userId) == 'string' then
  local set = KEYS[2] .. data.userId
  local left = redis.call('PTTL', set)
  if left >= 0 and left < tonumber(ARGV[1]) then
    redis.call('PEXPIRE', set, ARGV[1])
  end
end
return 1
`;

const SESSION_DESTROY_OTHERS_LUA = `
local removed = 0
for _, id in ipairs(redis.call('SMEMBERS', KEYS[1])) do
  if id ~= ARGV[1] then
    removed = removed + redis.call('DEL', KEYS[2] .. id)
    redis.call('SREM', KEYS[1], id)
  end
end
return removed
`;

/**
 * Redis-backed SessionStore compatible with `@tarvajs/security`'s `startSession({ store })`.
 */
export class RedisSessionStore {
  constructor(
    private readonly redis: RedisClient,
    private readonly namespace = "session:",
  ) {}

  private k(id: string): string {
    return `${this.namespace}${id}`;
  }

  async read(id: string): Promise<SessionDataLike | undefined> {
    const raw = await this.redis.get(this.k(id));
    if (raw === null) return undefined;
    return JSON.parse(raw) as SessionDataLike;
  }

  async write(id: string, data: SessionDataLike, ttlSeconds: number): Promise<void> {
    const ttlMs = Math.max(1, Math.floor(ttlSeconds * 1000));
    if (data.userId === undefined) {
      await this.redis.set(this.k(id), JSON.stringify(data), { px: ttlMs });
      return;
    }
    await this.redis.eval(
      SESSION_WRITE_LUA,
      [this.k(id), this.userKey(data.userId)],
      [JSON.stringify(data), ttlMs, id],
    );
  }

  async touch(id: string, ttlSeconds: number): Promise<boolean> {
    const ttlMs = Math.max(1, Math.floor(ttlSeconds * 1000));
    return Number(await this.redis.eval(SESSION_TOUCH_LUA, [this.k(id), this.k("user:")], [ttlMs])) === 1;
  }

  async destroy(id: string): Promise<void> {
    await this.redis.del(this.k(id));
  }

  /** Logs `userId` out everywhere except in session `currentId`. Returns how many sessions ended. */
  async destroyOthers(currentId: string, userId: string): Promise<number> {
    return Number(
      // The key prefix goes in as a key, so that the client adds its own prefix to it.
      await this.redis.eval(SESSION_DESTROY_OTHERS_LUA, [this.userKey(userId), this.k("")], [currentId]),
    );
  }

  private userKey(userId: string): string {
    return `${this.namespace}user:${userId}`;
  }
}

/**
 * Redis Pub/Sub broadcaster for horizontal fan-out across Tarva instances.
 */
export class RedisBroadcaster {
  constructor(
    private readonly redis: RedisClient,
    private readonly channelPrefix = "broadcast:",
    private readonly manager?: BroadcastManager,
  ) {}

  async publish(channel: string, event: string, data: unknown): Promise<number> {
    const envelope: BroadcastEvent = { channel, event, data };
    if (this.manager) {
      await this.manager.publish(channel, event, data);
    }
    return this.redis.publish(`${this.channelPrefix}${channel}`, JSON.stringify(envelope));
  }

  async subscribe(
    channel: string,
    handler: (event: BroadcastEvent) => void,
  ): Promise<{ unsubscribe(): Promise<void> }> {
    return this.redis.subscribe(`${this.channelPrefix}${channel}`, (msg) => {
      handler(JSON.parse(msg) as BroadcastEvent);
    });
  }
}

const REDIS_RATELIMIT_UPDATE_LUA = `
local maxAttempts = tonumber(ARGV[1])
local decayMs = tonumber(ARGV[2])
local rejectWhenExceeded = tonumber(ARGV[3])
local current = tonumber(redis.call("GET", KEYS[1]) or "0")
local pttl = redis.call("PTTL", KEYS[1])
if current > 0 and pttl <= 0 then
  current = 0
end
if rejectWhenExceeded == 1 and current >= maxAttempts then
  if pttl <= 0 then pttl = decayMs end
  return { 0, current, pttl }
end
local nextHits = redis.call("INCR", KEYS[1])
if nextHits == 1 or pttl <= 0 then
  redis.call("PEXPIRE", KEYS[1], decayMs)
  pttl = decayMs
end
return { 1, nextHits, pttl }
`;

/**
 * Redis-backed distributed `RateLimitStore` using atomic Lua fixed-window counters.
 */
export class RedisRateLimitStore implements RateLimitStore {
  constructor(
    private readonly redis: RedisClient,
    private readonly namespace = "ratelimit:",
  ) {}

  private k(key: string): string {
    return `${this.namespace}${key}`;
  }

  private now(): number {
    return Current.hasApp() ? Current.app().clock.now().getTime() : Date.now();
  }

  async check(key: string, maxAttempts: number, decaySeconds: number): Promise<RateLimitQuota> {
    const full = this.k(key);
    const raw = await this.redis.get(full);
    const hits = raw === null ? 0 : Number.parseInt(raw, 10) || 0;
    const pttl = hits > 0 ? await this.redis.pttl(full) : -1;
    const active = hits > 0 && pttl > 0;
    const effectiveHits = active ? hits : 0;
    const remainingMs = active ? pttl : decaySeconds * 1000;
    const resetAtMs = this.now() + remainingMs;
    if (effectiveHits >= maxAttempts) {
      throw new TooManyAttemptsException(maxAttempts, Math.max(1, Math.ceil(remainingMs / 1000)));
    }
    return {
      limit: maxAttempts,
      remaining: Math.max(0, maxAttempts - effectiveHits),
      resetAtMs,
    };
  }

  async attempt(key: string, maxAttempts: number, decaySeconds: number): Promise<RateLimitQuota> {
    return this.update(key, maxAttempts, decaySeconds, true);
  }

  async hit(key: string, maxAttempts: number, decaySeconds: number): Promise<RateLimitQuota> {
    return this.update(key, maxAttempts, decaySeconds, false);
  }

  async remaining(key: string, maxAttempts: number, _decaySeconds: number): Promise<number> {
    const full = this.k(key);
    const raw = await this.redis.get(full);
    if (raw === null) return maxAttempts;
    const pttl = await this.redis.pttl(full);
    if (pttl <= 0) return maxAttempts;
    const hits = Number.parseInt(raw, 10) || 0;
    return Math.max(0, maxAttempts - hits);
  }

  async clear(key: string): Promise<void> {
    await this.redis.del(this.k(key));
  }

  private async update(
    key: string,
    maxAttempts: number,
    decaySeconds: number,
    rejectWhenExceeded: boolean,
  ): Promise<RateLimitQuota> {
    const decayMs = Math.max(1, Math.floor(decaySeconds * 1000));
    const reply = await this.redis.eval(
      REDIS_RATELIMIT_UPDATE_LUA,
      [this.k(key)],
      [maxAttempts, decayMs, rejectWhenExceeded ? 1 : 0],
    );
    const arr = Array.isArray(reply) ? reply : [1, 1, decayMs];
    const allowed = Number(arr[0]) === 1;
    const hits = Number(arr[1]);
    const pttl = Math.max(1, Number(arr[2]));
    if (!allowed) {
      throw new TooManyAttemptsException(maxAttempts, Math.max(1, Math.ceil(pttl / 1000)));
    }
    return {
      limit: maxAttempts,
      remaining: Math.max(0, maxAttempts - hits),
      resetAtMs: this.now() + pttl,
    };
  }
}
