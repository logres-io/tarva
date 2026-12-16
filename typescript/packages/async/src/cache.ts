import { randomUUID } from "node:crypto";
import { Current, HttpException, type Middleware } from "@tarva/core";
import { Schema, type Database } from "@tarva/database";

export interface CacheLock {
  readonly key: string;
  readonly owner: string;
  release(): Promise<boolean>;
}

export interface CacheStore {
  get<T = unknown>(key: string): Promise<T | undefined>;
  put(key: string, value: unknown, ttlSeconds?: number): Promise<void>;
  has(key: string): Promise<boolean>;
  forget(key: string): Promise<boolean>;
  increment(key: string, by?: number, ttlSeconds?: number): Promise<number>;
  remember<T>(key: string, ttlSeconds: number, compute: () => T | Promise<T>): Promise<T>;
  acquireLock(key: string, ttlSeconds: number, owner?: string): Promise<CacheLock | undefined>;
  flush(): Promise<void>;
}

function nowMs(): number {
  return Current.hasApp() ? Current.app().clock.now().getTime() : Date.now();
}

export class MemoryCacheStore implements CacheStore {
  private readonly store = new Map<string, { value: unknown; expiresAt: number | null }>();
  private readonly locks = new Map<string, { owner: string; expiresAt: number }>();

  async get<T = unknown>(key: string): Promise<T | undefined> {
    const entry = this.store.get(key);
    if (!entry) return undefined;
    if (entry.expiresAt !== null && nowMs() >= entry.expiresAt) {
      this.store.delete(key);
      return undefined;
    }
    return structuredClone(entry.value) as T;
  }

  async put(key: string, value: unknown, ttlSeconds?: number): Promise<void> {
    const expiresAt = ttlSeconds !== undefined ? nowMs() + ttlSeconds * 1000 : null;
    this.store.set(key, { value: structuredClone(value), expiresAt });
  }

  async has(key: string): Promise<boolean> {
    return (await this.get(key)) !== undefined;
  }

  async forget(key: string): Promise<boolean> {
    return this.store.delete(key);
  }

  async increment(key: string, by = 1, ttlSeconds?: number): Promise<number> {
    const existing = await this.get<number>(key);
    const next = (typeof existing === "number" ? existing : 0) + by;
    const prevEntry = this.store.get(key);
    const expiresAt =
      prevEntry && prevEntry.expiresAt !== null && nowMs() < prevEntry.expiresAt
        ? prevEntry.expiresAt
        : ttlSeconds !== undefined
          ? nowMs() + ttlSeconds * 1000
          : null;
    this.store.set(key, { value: next, expiresAt });
    return next;
  }

  async remember<T>(key: string, ttlSeconds: number, compute: () => T | Promise<T>): Promise<T> {
    const existing = await this.get<T>(key);
    if (existing !== undefined) return existing;
    const computed = await compute();
    await this.put(key, computed, ttlSeconds);
    return computed;
  }

  async acquireLock(key: string, ttlSeconds: number, owner = randomUUID()): Promise<CacheLock | undefined> {
    const now = nowMs();
    const existing = this.locks.get(key);
    if (existing && now < existing.expiresAt) return undefined;
    this.locks.set(key, { owner, expiresAt: now + ttlSeconds * 1000 });
    return {
      key,
      owner,
      release: async () => {
        const curr = this.locks.get(key);
        if (curr && curr.owner === owner) {
          this.locks.delete(key);
          return true;
        }
        return false;
      },
    };
  }

  async flush(): Promise<void> {
    this.store.clear();
    this.locks.clear();
  }
}

export class DatabaseCacheStore implements CacheStore {
  constructor(
    private readonly db: Database,
    private readonly tableName = "tarva_cache",
    private readonly lockTableName = "tarva_cache_locks",
  ) {}

  async ensureTables(): Promise<void> {
    const schema = new Schema(this.db);
    if (!(await schema.hasTable(this.tableName))) {
      await schema.create(this.tableName, (t) => {
        t.string("key", 255).primary();
        t.text("value");
        t.bigInteger("expires_at").nullable().index();
      });
    }
    if (!(await schema.hasTable(this.lockTableName))) {
      await schema.create(this.lockTableName, (t) => {
        t.string("key", 255).primary();
        t.string("owner", 128);
        t.bigInteger("expires_at").index();
      });
    }
  }

  async get<T = unknown>(key: string): Promise<T | undefined> {
    const row = await this.db.table(this.tableName).where("key", key).first();
    if (!row) return undefined;
    const exp = row["expires_at"] === null ? null : Number(row["expires_at"]);
    if (exp !== null && nowMs() >= exp) {
      await this.forget(key);
      return undefined;
    }
    return JSON.parse(String(row["value"])) as T;
  }

  async put(key: string, value: unknown, ttlSeconds?: number): Promise<void> {
    const expiresAt = ttlSeconds !== undefined ? nowMs() + ttlSeconds * 1000 : null;
    await this.db.table(this.tableName).upsert(
      { key, value: JSON.stringify(value), expires_at: expiresAt },
      ["key"],
    );
  }

  async has(key: string): Promise<boolean> {
    return (await this.get(key)) !== undefined;
  }

  async forget(key: string): Promise<boolean> {
    return (await this.db.table(this.tableName).where("key", key).delete()) > 0;
  }

  async increment(key: string, by = 1, ttlSeconds?: number): Promise<number> {
    return this.db.transaction(async () => {
      const now = nowMs();
      const row = await this.db.table(this.tableName).where("key", key).first();
      const existingExp =
        row === undefined || row["expires_at"] === null ? null : Number(row["expires_at"]);
      const active = row !== undefined && (existingExp === null || now < existingExp);

      const existingVal = active ? (JSON.parse(String(row["value"])) as unknown) : undefined;
      const next = (typeof existingVal === "number" ? existingVal : 0) + by;
      const expiresAt =
        active && existingExp !== null
          ? existingExp
          : ttlSeconds !== undefined
            ? now + ttlSeconds * 1000
            : null;

      await this.db.table(this.tableName).upsert(
        { key, value: JSON.stringify(next), expires_at: expiresAt },
        ["key"],
      );
      return next;
    });
  }

  async remember<T>(key: string, ttlSeconds: number, compute: () => T | Promise<T>): Promise<T> {
    const existing = await this.get<T>(key);
    if (existing !== undefined) return existing;
    const computed = await compute();
    await this.put(key, computed, ttlSeconds);
    return computed;
  }

  async acquireLock(key: string, ttlSeconds: number, owner = randomUUID()): Promise<CacheLock | undefined> {
    const now = nowMs();
    const acquired = await this.db.transaction(async () => {
      await this.db
        .table(this.lockTableName)
        .where("key", key)
        .where("expires_at", "<=", now)
        .delete();
      const exists = await this.db.table(this.lockTableName).where("key", key).exists();
      if (exists) return false;
      await this.db.table(this.lockTableName).insert({
        key,
        owner,
        expires_at: now + ttlSeconds * 1000,
      });
      return true;
    });
    if (!acquired) return undefined;
    return {
      key,
      owner,
      release: async () => {
        const deleted = await this.db
          .table(this.lockTableName)
          .where("key", key)
          .where("owner", owner)
          .delete();
        return deleted > 0;
      },
    };
  }

  async flush(): Promise<void> {
    await this.db.table(this.tableName).delete();
    await this.db.table(this.lockTableName).delete();
  }
}

export interface RateLimitOptions {
  readonly cache: CacheStore;
  readonly maxAttempts: number;
  readonly decaySeconds: number;
  readonly keyGenerator?: (reqKey: string) => string;
}

export function throttle(options: RateLimitOptions): Middleware {
  return async (req, next) => {
    const baseKey = req.remoteAddress ?? "anonymous";
    const key = `throttle:${options.keyGenerator ? options.keyGenerator(baseKey) : `${req.path}:${baseKey}`}`;
    const hits = await options.cache.increment(key, 1, options.decaySeconds);
    const remaining = Math.max(0, options.maxAttempts - hits);
    if (hits > options.maxAttempts) {
      throw new HttpException(429, "Too Many Requests", [
        { name: "Retry-After", value: String(options.decaySeconds) },
        { name: "X-RateLimit-Limit", value: String(options.maxAttempts) },
        { name: "X-RateLimit-Remaining", value: "0" },
      ]);
    }
    const res = await next(req);
    return res
      .withHeader("X-RateLimit-Limit", String(options.maxAttempts))
      .withHeader("X-RateLimit-Remaining", String(remaining));
  };
}
