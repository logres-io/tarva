import { randomUUID } from "node:crypto";
import {
  Current,
  HttpException,
  SCOPE,
  ValidationException,
  type Middleware,
  type ScopeFrame,
  type TarvaRequest,
} from "@tarvajs/core";
import { Schema, type Database, type SqlRow } from "@tarvajs/database";

export interface CacheLock {
  readonly key: string;
  readonly owner: string;
  release(): Promise<boolean>;
}

export interface SemaphorePermit {
  readonly key: string;
  readonly token: string;
  release(): Promise<boolean>;
}

export interface CacheStore {
  get<T = unknown>(key: string): Promise<T | undefined>;
  put(key: string, value: unknown, ttlSeconds?: number): Promise<void>;
  has(key: string): Promise<boolean>;
  forget(key: string): Promise<boolean>;
  increment(key: string, by?: number, ttlSeconds?: number): Promise<number>;
  decrement?(key: string, by?: number, ttlSeconds?: number): Promise<number>;
  add?(key: string, value: unknown, ttlSeconds?: number): Promise<boolean>;
  touch?(key: string, ttlSeconds: number): Promise<boolean>;
  remember<T>(key: string, ttlSeconds: number, compute: () => T | Promise<T>): Promise<T>;
  acquireLock(key: string, ttlSeconds: number, owner?: string): Promise<CacheLock | undefined>;
  acquireSemaphore?(
    key: string,
    maxConcurrent: number,
    leaseSeconds: number,
    token?: string,
  ): Promise<SemaphorePermit | undefined>;
  flush(): Promise<void>;
  prune?(): Promise<number>;
}

function nowMs(): number {
  return Current.hasApp() ? Current.app().clock.now().getTime() : Date.now();
}

export class MemoryCacheStore implements CacheStore {
  private readonly store = new Map<string, { value: unknown; expiresAt: number | null }>();
  private readonly locks = new Map<string, { owner: string; expiresAt: number }>();
  private readonly semaphores = new Map<string, Map<string, number>>();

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

  async add(key: string, value: unknown, ttlSeconds?: number): Promise<boolean> {
    const existing = this.store.get(key);
    if (existing && (existing.expiresAt === null || nowMs() < existing.expiresAt)) {
      return false;
    }
    const expiresAt = ttlSeconds !== undefined ? nowMs() + ttlSeconds * 1000 : null;
    this.store.set(key, { value: structuredClone(value), expiresAt });
    return true;
  }

  async touch(key: string, ttlSeconds: number): Promise<boolean> {
    const existing = this.store.get(key);
    if (!existing) return false;
    const now = nowMs();
    if (existing.expiresAt !== null && now >= existing.expiresAt) {
      this.store.delete(key);
      return false;
    }
    existing.expiresAt = now + ttlSeconds * 1000;
    return true;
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

  async decrement(key: string, by = 1, ttlSeconds?: number): Promise<number> {
    return this.increment(key, -by, ttlSeconds);
  }

  async remember<T>(key: string, ttlSeconds: number, compute: () => T | Promise<T>): Promise<T> {
    const existing = await this.get<T>(key);
    if (existing !== undefined) return existing;
    const computed = await compute();
    await this.put(key, computed, ttlSeconds);
    return computed;
  }

  async acquireLock(
    key: string,
    ttlSeconds: number,
    owner = randomUUID(),
  ): Promise<CacheLock | undefined> {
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

  async acquireSemaphore(
    key: string,
    maxConcurrent: number,
    leaseSeconds: number,
    token = randomUUID(),
  ): Promise<SemaphorePermit | undefined> {
    if (maxConcurrent <= 0) return undefined;
    const now = nowMs();
    let permits = this.semaphores.get(key);
    if (!permits) {
      permits = new Map();
      this.semaphores.set(key, permits);
    }
    for (const [tok, exp] of permits) {
      if (now >= exp) permits.delete(tok);
    }
    if (permits.size >= maxConcurrent) return undefined;
    permits.set(token, now + leaseSeconds * 1000);
    return {
      key,
      token,
      release: async () => {
        const current = this.semaphores.get(key);
        if (!current) return false;
        const removed = current.delete(token);
        if (current.size === 0) this.semaphores.delete(key);
        return removed;
      },
    };
  }

  async flush(): Promise<void> {
    this.store.clear();
    this.locks.clear();
    this.semaphores.clear();
  }

  async prune(): Promise<number> {
    const now = nowMs();
    let pruned = 0;
    for (const [k, entry] of this.store) {
      if (entry.expiresAt !== null && now >= entry.expiresAt) {
        this.store.delete(k);
        pruned++;
      }
    }
    for (const [k, lock] of this.locks) {
      if (now >= lock.expiresAt) {
        this.locks.delete(k);
      }
    }
    for (const [k, permits] of this.semaphores) {
      for (const [tok, exp] of permits) {
        if (now >= exp) permits.delete(tok);
      }
      if (permits.size === 0) this.semaphores.delete(k);
    }
    return pruned;
  }
}

/** How often a transaction is run again after a deadlock. */
const TX_ATTEMPTS = 5;

/**
 * Changes one row while no other server can: `find` reads it with a lock, `change` uses it. When
 * there is no row, `create` may add it, or return `undefined` to look again. It runs outside the
 * transaction, because on MySQL the lock on a missing row would make concurrent inserts deadlock.
 */
async function changeRow<T>(
  db: Database,
  find: () => Promise<SqlRow | undefined>,
  change: (row: SqlRow) => Promise<T>,
  create: () => Promise<T | undefined>,
): Promise<T> {
  for (let attempt = 0; attempt < 100; attempt++) {
    const done = await db.transactionWithAttempts(TX_ATTEMPTS, async () => {
      const row = await find();
      return row && { value: await change(row) };
    });
    if (done) return done.value;
    const created = await create();
    if (created !== undefined) return created;
  }
  throw new Error("The database row kept disappearing while it was being changed.");
}

export class DatabaseCacheStore implements CacheStore {
  constructor(
    private readonly db: Database,
    private readonly tableName = "tarva_cache",
    private readonly lockTableName = "tarva_cache_locks",
    private readonly semaphoreTableName = "tarva_cache_semaphores",
  ) {}

  async ensureTables(): Promise<void> {
    const schema = new Schema(this.db);
    if (!(await schema.hasTable(this.tableName))) {
      await schema.create(this.tableName, (t) => {
        t.string("key", 255).primary();
        t.longText("value");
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
    if (!(await schema.hasTable(this.semaphoreTableName))) {
      await schema.create(this.semaphoreTableName, (t) => {
        t.string("id", 255).primary();
        t.string("key", 255).index();
        t.string("token", 128);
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
    const row = { key, value: JSON.stringify(value), expires_at: expiresAt };
    const write = () => this.db.table(this.tableName).upsert(row, ["key"]);
    // On MySQL several writes of a new key can deadlock.
    await (this.db.dialect === "mysql" ? this.db.transactionWithAttempts(TX_ATTEMPTS, write) : write());
  }

  async add(key: string, value: unknown, ttlSeconds?: number): Promise<boolean> {
    const now = nowMs();
    const expiresAt = ttlSeconds !== undefined ? now + ttlSeconds * 1000 : null;
    const row = { value: JSON.stringify(value), expires_at: expiresAt };
    if (await this.db.table(this.tableName).insertOrIgnore({ key, ...row })) return true;
    // Take over an expired entry; the condition lets only one caller do so.
    const taken = await this.db.transactionWithAttempts(TX_ATTEMPTS, () =>
      this.db.table(this.tableName).where("key", key).where("expires_at", "<=", now).update(row),
    );
    return taken > 0;
  }

  async touch(key: string, ttlSeconds: number): Promise<boolean> {
    const now = nowMs();
    return this.db.transactionWithAttempts(TX_ATTEMPTS, async () => {
      const row = await this.db.table(this.tableName).where("key", key).lockForUpdate().first();
      if (!row) return false;
      const exp = row["expires_at"] === null ? null : Number(row["expires_at"]);
      if (exp !== null && now >= exp) {
        await this.db.table(this.tableName).where("key", key).delete();
        return false;
      }
      await this.db
        .table(this.tableName)
        .where("key", key)
        .update({ expires_at: now + ttlSeconds * 1000 });
      return true;
    });
  }

  async has(key: string): Promise<boolean> {
    return (await this.get(key)) !== undefined;
  }

  async forget(key: string): Promise<boolean> {
    return (await this.db.table(this.tableName).where("key", key).delete()) > 0;
  }

  async increment(key: string, by = 1, ttlSeconds?: number): Promise<number> {
    const table = () => this.db.table(this.tableName);
    const add = (row: SqlRow | undefined) => {
      const now = nowMs();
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

      return { next, value: JSON.stringify(next), expires_at: expiresAt };
    };
    return changeRow(
      this.db,
      () => table().where("key", key).lockForUpdate().first(),
      async (row) => {
        const { next, ...values } = add(row);
        await table().where("key", key).update(values);
        return next;
      },
      async () => {
        const { next, ...values } = add(undefined);
        return (await table().insertOrIgnore({ key, ...values })) ? next : undefined;
      },
    );
  }

  async decrement(key: string, by = 1, ttlSeconds?: number): Promise<number> {
    return this.increment(key, -by, ttlSeconds);
  }

  async remember<T>(key: string, ttlSeconds: number, compute: () => T | Promise<T>): Promise<T> {
    const existing = await this.get<T>(key);
    if (existing !== undefined) return existing;
    const computed = await compute();
    await this.put(key, computed, ttlSeconds);
    return computed;
  }

  async acquireLock(
    key: string,
    ttlSeconds: number,
    owner = randomUUID(),
  ): Promise<CacheLock | undefined> {
    const now = nowMs();
    const row = { owner, expires_at: now + ttlSeconds * 1000 };
    // Each statement lets one caller through: for a free lock, then for an expired one.
    const acquired =
      (await this.db.table(this.lockTableName).insertOrIgnore({ key, ...row })) ||
      (await this.db.transactionWithAttempts(TX_ATTEMPTS, () =>
        this.db.table(this.lockTableName).where("key", key).where("expires_at", "<=", now).update(row),
      )) > 0;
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

  async acquireSemaphore(
    key: string,
    maxConcurrent: number,
    leaseSeconds: number,
    token = randomUUID(),
  ): Promise<SemaphorePermit | undefined> {
    if (maxConcurrent <= 0) return undefined;
    const now = nowMs();
    const permits = () => this.db.table(this.semaphoreTableName);
    // A row without a token stands for the semaphore. Callers lock it to count one after another.
    const guard = `${key}:`;
    const acquired = await changeRow(
      this.db,
      () => permits().where("id", guard).lockForUpdate().first(),
      async () => {
        await permits().where("key", key).where("token", "!=", "").where("expires_at", "<=", now).delete();
        const active = await permits().where("key", key).where("token", "!=", "").count();
        if (active >= maxConcurrent) return false;
        await permits().insert({
          id: `${key}:${token}`,
          key,
          token,
          expires_at: now + leaseSeconds * 1000,
        });
        return true;
      },
      async () => {
        await permits().insertOrIgnore({ id: guard, key, token: "", expires_at: 0 });
        return undefined;
      },
    );
    if (!acquired) return undefined;
    return {
      key,
      token,
      release: async () => {
        const deleted = await this.db
          .table(this.semaphoreTableName)
          .where("key", key)
          .where("token", token)
          .delete();
        return deleted > 0;
      },
    };
  }

  async flush(): Promise<void> {
    await this.db.table(this.tableName).delete();
    await this.db.table(this.lockTableName).delete();
    try {
      await this.db.table(this.semaphoreTableName).delete();
    } catch {
      // Semaphore table may not exist on older schemas
    }
  }

  async prune(): Promise<number> {
    const now = nowMs();
    const pruned = await this.db
      .table(this.tableName)
      .whereNotNull("expires_at")
      .where("expires_at", "<=", now)
      .delete();
    await this.db.table(this.lockTableName).where("expires_at", "<=", now).delete();
    try {
      await this.db.table(this.semaphoreTableName).where("expires_at", "<=", now).delete();
    } catch {
      // Semaphore table may not exist on older schemas
    }
    return pruned;
  }
}

/**
 * Failover `CacheStore` that falls back across backing stores in order when a cache operation
 * throws. Atomic locks and distributed semaphores NEVER fail over and always run against the
 * primary store (`stores[0]`).
 */
export class FailoverCacheStore implements CacheStore {
  private readonly stores: readonly CacheStore[];

  constructor(stores: readonly CacheStore[]) {
    if (stores.length === 0) {
      throw new Error("FailoverCacheStore requires at least one backing store.");
    }
    this.stores = [...stores];
  }

  private async tryEach<T>(op: string, fn: (store: CacheStore) => Promise<T>): Promise<T> {
    let lastError: unknown;
    for (let i = 0; i < this.stores.length; i++) {
      try {
        return await fn(this.stores[i]!);
      } catch (err) {
        lastError = err;
        if (Current.hasApp()) {
          Current.app().logger.warn("Cache failover store failed", {
            operation: op,
            storeIndex: i,
            error: err instanceof Error ? err.message : String(err),
          });
        }
      }
    }
    throw lastError;
  }

  get<T = unknown>(key: string): Promise<T | undefined> {
    return this.tryEach("get", (s) => s.get<T>(key));
  }

  put(key: string, value: unknown, ttlSeconds?: number): Promise<void> {
    return this.tryEach("put", (s) => s.put(key, value, ttlSeconds));
  }

  has(key: string): Promise<boolean> {
    return this.tryEach("has", (s) => s.has(key));
  }

  forget(key: string): Promise<boolean> {
    return this.tryEach("forget", (s) => s.forget(key));
  }

  increment(key: string, by = 1, ttlSeconds?: number): Promise<number> {
    return this.tryEach("increment", (s) => s.increment(key, by, ttlSeconds));
  }

  decrement(key: string, by = 1, ttlSeconds?: number): Promise<number> {
    return this.tryEach("decrement", (s) =>
      s.decrement ? s.decrement(key, by, ttlSeconds) : s.increment(key, -by, ttlSeconds),
    );
  }

  add(key: string, value: unknown, ttlSeconds?: number): Promise<boolean> {
    return this.tryEach("add", async (s) => {
      if (s.add) return s.add(key, value, ttlSeconds);
      if (await s.has(key)) return false;
      await s.put(key, value, ttlSeconds);
      return true;
    });
  }

  touch(key: string, ttlSeconds: number): Promise<boolean> {
    return this.tryEach("touch", async (s) => {
      if (s.touch) return s.touch(key, ttlSeconds);
      const val = await s.get(key);
      if (val === undefined) return false;
      await s.put(key, val, ttlSeconds);
      return true;
    });
  }

  remember<T>(key: string, ttlSeconds: number, compute: () => T | Promise<T>): Promise<T> {
    return this.tryEach("remember", (s) => s.remember(key, ttlSeconds, compute));
  }

  flush(): Promise<void> {
    return this.tryEach("flush", (s) => s.flush());
  }

  prune(): Promise<number> {
    return this.tryEach("prune", (s) => (s.prune ? s.prune() : Promise.resolve(0)));
  }

  // Atomic locks NEVER fail over — always delegate strictly to primary store.
  acquireLock(key: string, ttlSeconds: number, owner?: string): Promise<CacheLock | undefined> {
    return this.stores[0]!.acquireLock(key, ttlSeconds, owner);
  }

  // Distributed semaphores NEVER fail over — always delegate strictly to primary store.
  acquireSemaphore(
    key: string,
    maxConcurrent: number,
    leaseSeconds: number,
    token?: string,
  ): Promise<SemaphorePermit | undefined> {
    const primary = this.stores[0]!;
    if (!primary.acquireSemaphore) {
      throw new Error("Primary cache store does not support acquireSemaphore().");
    }
    return primary.acquireSemaphore(key, maxConcurrent, leaseSeconds, token);
  }
}

/**
 * Null / discard `CacheStore` that drops all writes and reports misses on every read.
 */
export class DiscardCacheStore implements CacheStore {
  async get<T = unknown>(_key: string): Promise<T | undefined> {
    return undefined;
  }

  async put(_key: string, _value: unknown, _ttlSeconds?: number): Promise<void> {}

  async add(_key: string, _value: unknown, _ttlSeconds?: number): Promise<boolean> {
    return true;
  }

  async touch(_key: string, _ttlSeconds: number): Promise<boolean> {
    return false;
  }

  async has(_key: string): Promise<boolean> {
    return false;
  }

  async forget(_key: string): Promise<boolean> {
    return false;
  }

  async increment(_key: string, by = 1): Promise<number> {
    return by;
  }

  async decrement(_key: string, by = 1): Promise<number> {
    return -by;
  }

  async remember<T>(_key: string, _ttlSeconds: number, compute: () => T | Promise<T>): Promise<T> {
    return compute();
  }

  async acquireLock(
    key: string,
    _ttlSeconds: number,
    owner = randomUUID(),
  ): Promise<CacheLock | undefined> {
    return {
      key,
      owner,
      release: async () => true,
    };
  }

  async acquireSemaphore(
    key: string,
    _maxConcurrent: number,
    _leaseSeconds: number,
    token = randomUUID(),
  ): Promise<SemaphorePermit | undefined> {
    return {
      key,
      token,
      release: async () => true,
    };
  }

  async flush(): Promise<void> {}

  async prune(): Promise<number> {
    return 0;
  }
}

interface FlexibleEnvelope<T = unknown> {
  readonly __tarvaFlexible: 1;
  readonly value: T;
  readonly freshUntil: number;
  readonly staleUntil: number;
}

function isFlexibleEnvelope(val: unknown): val is FlexibleEnvelope {
  return (
    typeof val === "object" &&
    val !== null &&
    (val as Record<string, unknown>)["__tarvaFlexible"] === 1 &&
    typeof (val as Record<string, unknown>)["freshUntil"] === "number" &&
    typeof (val as Record<string, unknown>)["staleUntil"] === "number"
  );
}

const MEMO_MISS = Symbol("tarva.cache.memo_miss");
const SCOPE_MEMO_STORE = new WeakMap<ScopeFrame, Map<string, Map<string, unknown>>>();

export interface CacheRepositoryOptions {
  readonly prefix?: string;
  readonly name?: string;
}

/**
 * High-level cache repository wrapping a `CacheStore` with key prefixing, `pull`, `many`,
 * `add`, `putMany`, `touch`, `rememberForever`, stale-while-revalidate `flexible`, and
 * per-request `memo()` via `SCOPE`.
 */
export class CacheRepository {
  private readonly prefix: string;
  private readonly repoId: string;
  private readonly memoized: boolean;
  private readonly inflightRefreshes = new Map<string, Promise<void>>();

  constructor(
    readonly store: CacheStore,
    prefixOrOptions?: string | CacheRepositoryOptions,
    memoized = false,
    repoId?: string,
  ) {
    if (typeof prefixOrOptions === "string") {
      this.prefix = prefixOrOptions;
      this.repoId = repoId ?? `repo:${randomUUID()}`;
    } else {
      this.prefix = prefixOrOptions?.prefix ?? "";
      this.repoId = repoId ?? prefixOrOptions?.name ?? `repo:${randomUUID()}`;
    }
    this.memoized = memoized;
  }

  private k(key: string): string {
    return this.prefix ? `${this.prefix}${key}` : key;
  }

  private getScopeMemoMap(create: boolean): Map<string, unknown> | undefined {
    if (!this.memoized) return undefined;
    const frame = SCOPE.getStore();
    if (!frame) return undefined;
    let byRepo = SCOPE_MEMO_STORE.get(frame);
    if (!byRepo) {
      if (!create) return undefined;
      byRepo = new Map();
      SCOPE_MEMO_STORE.set(frame, byRepo);
    }
    let map = byRepo.get(this.repoId);
    if (!map) {
      if (!create) return undefined;
      map = new Map();
      byRepo.set(this.repoId, map);
    }
    return map;
  }

  private memoPut(key: string, value: unknown): void {
    const map = this.getScopeMemoMap(true);
    if (map) map.set(key, value);
  }

  private memoClear(key?: string): void {
    const map = this.getScopeMemoMap(false);
    if (!map) return;
    if (key === undefined) map.clear();
    else map.delete(key);
  }

  /** Returns a per-request memoized view of this repository backed by `SCOPE`. */
  memo(): CacheRepository {
    if (this.memoized) return this;
    return new CacheRepository(this.store, { prefix: this.prefix }, true, this.repoId);
  }

  async get<T = unknown>(
    key: string,
    defaultValue?: T | (() => T | Promise<T>),
  ): Promise<T | undefined> {
    if (this.memoized) {
      const map = this.getScopeMemoMap(false);
      if (map && map.has(key)) {
        const cached = map.get(key);
        if (cached !== MEMO_MISS) return structuredClone(cached) as T;
        if (defaultValue !== undefined) {
          return typeof defaultValue === "function"
            ? await (defaultValue as () => T | Promise<T>)()
            : defaultValue;
        }
        return undefined;
      }
    }
    const found = await this.store.get<T>(this.k(key));
    if (found === undefined) {
      this.memoPut(key, MEMO_MISS);
      if (defaultValue !== undefined) {
        return typeof defaultValue === "function"
          ? await (defaultValue as () => T | Promise<T>)()
          : defaultValue;
      }
      return undefined;
    }
    this.memoPut(key, structuredClone(found));
    return found;
  }

  async has(key: string): Promise<boolean> {
    return (await this.get(key)) !== undefined;
  }

  async pull<T = unknown>(
    key: string,
    defaultValue?: T | (() => T | Promise<T>),
  ): Promise<T | undefined> {
    const value = await this.get<T>(key, defaultValue);
    await this.forget(key);
    return value;
  }

  async many<T = unknown>(keys: readonly string[]): Promise<Record<string, T | undefined>> {
    const out: Record<string, T | undefined> = {};
    for (const key of keys) {
      out[key] = await this.get<T>(key);
    }
    return out;
  }

  async put(key: string, value: unknown, ttlSeconds?: number): Promise<void> {
    await this.store.put(this.k(key), value, ttlSeconds);
    this.memoClear(key);
  }

  async add(key: string, value: unknown, ttlSeconds?: number): Promise<boolean> {
    const fullKey = this.k(key);
    let added: boolean;
    if (this.store.add) {
      added = await this.store.add(fullKey, value, ttlSeconds);
    } else if (await this.store.has(fullKey)) {
      added = false;
    } else {
      await this.store.put(fullKey, value, ttlSeconds);
      added = true;
    }
    if (added) this.memoClear(key);
    return added;
  }

  async putMany(values: Record<string, unknown>, ttlSeconds?: number): Promise<void> {
    for (const [k, v] of Object.entries(values)) {
      await this.put(k, v, ttlSeconds);
    }
  }

  async touch(key: string, ttlSeconds: number): Promise<boolean> {
    const fullKey = this.k(key);
    if (this.store.touch) {
      return this.store.touch(fullKey, ttlSeconds);
    }
    const existing = await this.store.get(fullKey);
    if (existing === undefined) return false;
    await this.store.put(fullKey, existing, ttlSeconds);
    return true;
  }

  async remember<T>(key: string, ttlSeconds: number, compute: () => T | Promise<T>): Promise<T> {
    const existing = await this.get<T>(key);
    if (existing !== undefined) return existing;
    const computed = await compute();
    await this.put(key, computed, ttlSeconds);
    return computed;
  }

  async rememberForever<T>(key: string, compute: () => T | Promise<T>): Promise<T> {
    const existing = await this.get<T>(key);
    if (existing !== undefined) return existing;
    const computed = await compute();
    await this.put(key, computed);
    return computed;
  }

  /**
   * Stale-while-revalidate caching:
   * - `0 .. freshMs`: returns cached value immediately without refreshing.
   * - `freshMs .. staleMs`: returns stale value immediately and triggers a background refresh.
   * - `>= staleMs` or cache miss: computes synchronously and persists fresh envelope.
   */
  async flexible<T>(
    key: string,
    ttlMs: readonly [freshMs: number, staleMs: number],
    compute: () => T | Promise<T>,
  ): Promise<T> {
    const [freshMs, rawStaleMs] = ttlMs;
    const staleMs = Math.max(freshMs, rawStaleMs);
    const fullKey = this.k(key);
    const now = nowMs();
    const raw = await this.store.get<unknown>(fullKey);

    const storeEnvelope = async (val: T): Promise<void> => {
      const t = nowMs();
      const env: FlexibleEnvelope<T> = {
        __tarvaFlexible: 1,
        value: val,
        freshUntil: t + freshMs,
        staleUntil: t + staleMs,
      };
      const storeTtlSeconds = Math.max(1, Math.ceil(staleMs / 1000) + 1);
      await this.store.put(fullKey, env, storeTtlSeconds);
      this.memoClear(key);
    };

    if (isFlexibleEnvelope(raw) && now < raw.staleUntil) {
      if (now >= raw.freshUntil && !this.inflightRefreshes.has(fullKey)) {
        const refreshTask = (async () => {
          const lock = await this.store.acquireLock(`flexible_refresh:${fullKey}`, 30);
          if (!lock) return;
          try {
            const refreshed = await compute();
            await storeEnvelope(refreshed);
          } catch {
            // Swallow background refresh errors so stale callers are never impacted
          } finally {
            await lock.release().catch(() => {});
          }
        })().finally(() => {
          this.inflightRefreshes.delete(fullKey);
        });
        this.inflightRefreshes.set(fullKey, refreshTask);
      }
      return structuredClone(raw.value) as T;
    }

    const computed = await compute();
    await storeEnvelope(computed);
    return computed;
  }

  async increment(key: string, by = 1, ttlSeconds?: number): Promise<number> {
    const next = await this.store.increment(this.k(key), by, ttlSeconds);
    this.memoClear(key);
    return next;
  }

  async decrement(key: string, by = 1, ttlSeconds?: number): Promise<number> {
    const next = this.store.decrement
      ? await this.store.decrement(this.k(key), by, ttlSeconds)
      : await this.store.increment(this.k(key), -by, ttlSeconds);
    this.memoClear(key);
    return next;
  }

  async forget(key: string): Promise<boolean> {
    const removed = await this.store.forget(this.k(key));
    this.memoClear(key);
    return removed;
  }

  async flush(): Promise<void> {
    await this.store.flush();
    this.memoClear();
  }

  async prune(): Promise<number> {
    return this.store.prune ? this.store.prune() : 0;
  }

  acquireLock(key: string, ttlSeconds: number, owner?: string): Promise<CacheLock | undefined> {
    return this.store.acquireLock(this.k(key), ttlSeconds, owner);
  }

  acquireSemaphore(
    key: string,
    maxConcurrent: number,
    leaseSeconds: number,
    token?: string,
  ): Promise<SemaphorePermit | undefined> {
    if (!this.store.acquireSemaphore) {
      throw new Error("Underlying CacheStore does not support acquireSemaphore().");
    }
    return this.store.acquireSemaphore(this.k(key), maxConcurrent, leaseSeconds, token);
  }
}

export interface CacheManagerOptions {
  readonly defaultName?: string;
  readonly prefix?: string;
}

/**
 * Multi-store cache registry and facade wrapping named `CacheRepository` instances.
 */
export class CacheManager {
  private readonly repositories = new Map<string, CacheRepository>();
  private defaultStoreName: string;
  private readonly defaultPrefix: string;

  constructor(defaultStore?: CacheStore | CacheRepository, options: CacheManagerOptions = {}) {
    this.defaultStoreName = options.defaultName ?? "default";
    this.defaultPrefix = options.prefix ?? "";
    const initial = defaultStore ?? new MemoryCacheStore();
    this.register(this.defaultStoreName, initial);
  }

  register(name: string, store: CacheStore | CacheRepository, prefix = this.defaultPrefix): this {
    const repo =
      store instanceof CacheRepository
        ? store
        : new CacheRepository(store, { prefix, name: `cache:${name}` });
    this.repositories.set(name, repo);
    return this;
  }

  setDefault(name: string): this {
    if (!this.repositories.has(name)) {
      throw new Error(`Cache store "${name}" is not registered.`);
    }
    this.defaultStoreName = name;
    return this;
  }

  store(name?: string): CacheRepository {
    const target = name ?? this.defaultStoreName;
    const repo = this.repositories.get(target);
    if (!repo) {
      throw new Error(`Cache store "${target}" is not registered.`);
    }
    return repo;
  }

  use(name: string): CacheRepository {
    return this.store(name);
  }

  memo(name?: string): CacheRepository {
    return this.store(name).memo();
  }

  get<T = unknown>(
    key: string,
    defaultValue?: T | (() => T | Promise<T>),
  ): Promise<T | undefined> {
    return this.store().get<T>(key, defaultValue);
  }

  has(key: string): Promise<boolean> {
    return this.store().has(key);
  }

  pull<T = unknown>(
    key: string,
    defaultValue?: T | (() => T | Promise<T>),
  ): Promise<T | undefined> {
    return this.store().pull<T>(key, defaultValue);
  }

  many<T = unknown>(keys: readonly string[]): Promise<Record<string, T | undefined>> {
    return this.store().many<T>(keys);
  }

  put(key: string, value: unknown, ttlSeconds?: number): Promise<void> {
    return this.store().put(key, value, ttlSeconds);
  }

  add(key: string, value: unknown, ttlSeconds?: number): Promise<boolean> {
    return this.store().add(key, value, ttlSeconds);
  }

  putMany(values: Record<string, unknown>, ttlSeconds?: number): Promise<void> {
    return this.store().putMany(values, ttlSeconds);
  }

  touch(key: string, ttlSeconds: number): Promise<boolean> {
    return this.store().touch(key, ttlSeconds);
  }

  remember<T>(key: string, ttlSeconds: number, compute: () => T | Promise<T>): Promise<T> {
    return this.store().remember(key, ttlSeconds, compute);
  }

  rememberForever<T>(key: string, compute: () => T | Promise<T>): Promise<T> {
    return this.store().rememberForever(key, compute);
  }

  flexible<T>(
    key: string,
    ttlMs: readonly [freshMs: number, staleMs: number],
    compute: () => T | Promise<T>,
  ): Promise<T> {
    return this.store().flexible(key, ttlMs, compute);
  }

  increment(key: string, by = 1, ttlSeconds?: number): Promise<number> {
    return this.store().increment(key, by, ttlSeconds);
  }

  decrement(key: string, by = 1, ttlSeconds?: number): Promise<number> {
    return this.store().decrement(key, by, ttlSeconds);
  }

  forget(key: string): Promise<boolean> {
    return this.store().forget(key);
  }

  flush(): Promise<void> {
    return this.store().flush();
  }

  prune(): Promise<number> {
    return this.store().prune();
  }

  acquireLock(key: string, ttlSeconds: number, owner?: string): Promise<CacheLock | undefined> {
    return this.store().acquireLock(key, ttlSeconds, owner);
  }

  acquireSemaphore(
    key: string,
    maxConcurrent: number,
    leaseSeconds: number,
    token?: string,
  ): Promise<SemaphorePermit | undefined> {
    return this.store().acquireSemaphore(key, maxConcurrent, leaseSeconds, token);
  }
}

// ---- Rate Limiting & Concurrency Limiting ----

/**
 * Thrown when a rate limit or concurrency limit is exceeded.
 * Maps to HTTP 429 with `Retry-After`, `X-RateLimit-Limit`, and `X-RateLimit-Remaining: 0`.
 */
export class TooManyAttemptsException extends HttpException {
  readonly isTarvaTooManyAttempts = true;
  readonly limit: number;
  readonly retryAfterSeconds: number;

  constructor(
    limit: number,
    retryAfterSeconds: number,
    message = "Too Many Requests",
    extraHeaders: readonly { readonly name: string; readonly value: string }[] = [],
  ) {
    const safeRetry = Math.max(1, Math.ceil(retryAfterSeconds));
    super(429, message, [
      { name: "Retry-After", value: String(safeRetry) },
      { name: "X-RateLimit-Limit", value: String(limit) },
      { name: "X-RateLimit-Remaining", value: "0" },
      ...extraHeaders,
    ]);
    this.name = "TooManyAttemptsException";
    this.limit = limit;
    this.retryAfterSeconds = safeRetry;
  }

  /** Converts this throttle error into a field-level `ValidationException`, replacing `:seconds`. */
  on(field: string, message: string): ValidationException {
    return new ValidationException({
      [field]: message.replace(/:seconds/g, String(this.retryAfterSeconds)),
    });
  }
}

export interface RateLimitQuota {
  readonly limit: number;
  readonly remaining: number;
  readonly resetAtMs: number;
}

export interface RateLimitStore {
  attempt(key: string, maxAttempts: number, decaySeconds: number): Promise<RateLimitQuota>;
  check(key: string, maxAttempts: number, decaySeconds: number): Promise<RateLimitQuota>;
  hit(key: string, maxAttempts: number, decaySeconds: number): Promise<RateLimitQuota>;
  remaining(key: string, maxAttempts: number, decaySeconds: number): Promise<number>;
  clear(key: string): Promise<void>;
}

/** Process-local in-memory fixed-window rate-limit store. */
export class MemoryRateLimitStore implements RateLimitStore {
  private readonly buckets = new Map<string, { hits: number; resetAtMs: number }>();

  private activeBucket(key: string, now: number): { hits: number; resetAtMs: number } | undefined {
    const entry = this.buckets.get(key);
    if (!entry) return undefined;
    if (now >= entry.resetAtMs) {
      this.buckets.delete(key);
      return undefined;
    }
    return entry;
  }

  async check(key: string, maxAttempts: number, decaySeconds: number): Promise<RateLimitQuota> {
    const now = nowMs();
    const entry = this.activeBucket(key, now);
    const hits = entry?.hits ?? 0;
    const resetAtMs = entry?.resetAtMs ?? now + decaySeconds * 1000;
    if (hits >= maxAttempts) {
      throw new TooManyAttemptsException(maxAttempts, Math.max(1, Math.ceil((resetAtMs - now) / 1000)));
    }
    return { limit: maxAttempts, remaining: Math.max(0, maxAttempts - hits), resetAtMs };
  }

  async attempt(key: string, maxAttempts: number, decaySeconds: number): Promise<RateLimitQuota> {
    const now = nowMs();
    const existing = this.activeBucket(key, now);
    const resetAtMs = existing?.resetAtMs ?? now + decaySeconds * 1000;
    const currentHits = existing?.hits ?? 0;
    if (currentHits >= maxAttempts) {
      throw new TooManyAttemptsException(maxAttempts, Math.max(1, Math.ceil((resetAtMs - now) / 1000)));
    }
    const nextHits = currentHits + 1;
    this.buckets.set(key, { hits: nextHits, resetAtMs });
    return { limit: maxAttempts, remaining: Math.max(0, maxAttempts - nextHits), resetAtMs };
  }

  async hit(key: string, maxAttempts: number, decaySeconds: number): Promise<RateLimitQuota> {
    const now = nowMs();
    const existing = this.activeBucket(key, now);
    const resetAtMs = existing?.resetAtMs ?? now + decaySeconds * 1000;
    const nextHits = (existing?.hits ?? 0) + 1;
    this.buckets.set(key, { hits: nextHits, resetAtMs });
    return { limit: maxAttempts, remaining: Math.max(0, maxAttempts - nextHits), resetAtMs };
  }

  async remaining(key: string, maxAttempts: number, _decaySeconds: number): Promise<number> {
    const entry = this.activeBucket(key, nowMs());
    return Math.max(0, maxAttempts - (entry?.hits ?? 0));
  }

  async clear(key: string): Promise<void> {
    this.buckets.delete(key);
  }
}

/** SQL database-backed `RateLimitStore` sharing fixed-window quotas across instances. */
export class DatabaseRateLimitStore implements RateLimitStore {
  constructor(
    private readonly db: Database,
    private readonly tableName = "tarva_rate_limits",
  ) {}

  async ensureTable(): Promise<void> {
    const schema = new Schema(this.db);
    if (await schema.hasTable(this.tableName)) return;
    await schema.create(this.tableName, (t) => {
      t.string("key", 255).primary();
      t.integer("hits").default(0);
      t.bigInteger("reset_at_ms").index();
    });
  }

  async check(key: string, maxAttempts: number, decaySeconds: number): Promise<RateLimitQuota> {
    const now = nowMs();
    const row = await this.db.table(this.tableName).where("key", key).first();
    const resetAtMs = row ? Number(row["reset_at_ms"]) : now + decaySeconds * 1000;
    const active = row !== undefined && now < resetAtMs;
    const hits = active ? Number(row["hits"]) : 0;
    const effectiveReset = active ? resetAtMs : now + decaySeconds * 1000;
    if (hits >= maxAttempts) {
      throw new TooManyAttemptsException(
        maxAttempts,
        Math.max(1, Math.ceil((effectiveReset - now) / 1000)),
      );
    }
    return {
      limit: maxAttempts,
      remaining: Math.max(0, maxAttempts - hits),
      resetAtMs: effectiveReset,
    };
  }

  async attempt(key: string, maxAttempts: number, decaySeconds: number): Promise<RateLimitQuota> {
    return this.update(key, maxAttempts, decaySeconds, true);
  }

  async hit(key: string, maxAttempts: number, decaySeconds: number): Promise<RateLimitQuota> {
    return this.update(key, maxAttempts, decaySeconds, false);
  }

  async remaining(key: string, maxAttempts: number, _decaySeconds: number): Promise<number> {
    const now = nowMs();
    const row = await this.db.table(this.tableName).where("key", key).first();
    if (!row || now >= Number(row["reset_at_ms"])) return maxAttempts;
    return Math.max(0, maxAttempts - Number(row["hits"]));
  }

  async clear(key: string): Promise<void> {
    await this.db.table(this.tableName).where("key", key).delete();
  }

  async prune(): Promise<number> {
    return this.db.table(this.tableName).where("reset_at_ms", "<=", nowMs()).delete();
  }

  private async update(
    key: string,
    maxAttempts: number,
    decaySeconds: number,
    rejectWhenExceeded: boolean,
  ): Promise<RateLimitQuota> {
    const now = nowMs();
    const table = () => this.db.table(this.tableName);
    const change = async (row: SqlRow) => {
      const existingReset = Number(row["reset_at_ms"]);
      const active = now < existingReset;
      const currentHits = active ? Number(row["hits"]) : 0;
      const resetAtMs = active ? existingReset : now + decaySeconds * 1000;

      if (rejectWhenExceeded && currentHits >= maxAttempts) {
        throw new TooManyAttemptsException(
          maxAttempts,
          Math.max(1, Math.ceil((resetAtMs - now) / 1000)),
        );
      }

      const nextHits = currentHits + 1;
      await table().where("key", key).update({ hits: nextHits, reset_at_ms: resetAtMs });
      return {
        limit: maxAttempts,
        remaining: Math.max(0, maxAttempts - nextHits),
        resetAtMs,
      };
    };
    return changeRow(this.db, () => table().where("key", key).lockForUpdate().first(), change, async () => {
      await table().insertOrIgnore({ key, hits: 0, reset_at_ms: now + decaySeconds * 1000 });
      return undefined;
    });
  }
}

export interface RateLimitOptions {
  readonly cache?: CacheStore;
  readonly store?: RateLimitStore;
  readonly maxAttempts: number;
  readonly decaySeconds: number;
  readonly keyGenerator?: (reqKey: string) => string;
}

export function throttle(options: RateLimitOptions): Middleware {
  return async (req, next) => {
    const baseKey = req.remoteAddress ?? "anonymous";
    const key = `throttle:${options.keyGenerator ? options.keyGenerator(baseKey) : `${req.path}:${baseKey}`}`;

    let remaining: number;
    if (options.store) {
      const quota = await options.store.attempt(key, options.maxAttempts, options.decaySeconds);
      remaining = quota.remaining;
    } else if (options.cache) {
      const hits = await options.cache.increment(key, 1, options.decaySeconds);
      remaining = Math.max(0, options.maxAttempts - hits);
      if (hits > options.maxAttempts) {
        throw new TooManyAttemptsException(options.maxAttempts, options.decaySeconds);
      }
    } else {
      throw new Error("throttle() requires either `cache` or `store`.");
    }

    const res = await next(req);
    return res
      .withHeader("X-RateLimit-Limit", String(options.maxAttempts))
      .withHeader("X-RateLimit-Remaining", String(remaining));
  };
}

export interface ConcurrencyLimitOptions {
  readonly maxConcurrent: number;
  readonly cache?: CacheStore | CacheRepository;
  readonly leaseSeconds?: number;
  readonly maxWaitMs?: number;
  readonly bucket?: string;
  readonly keyGenerator?: (req: TarvaRequest) => string;
  readonly global?: boolean;
}

function sleepMs(ms: number): Promise<void> {
  return new Promise((resolve) => {
    const t = setTimeout(resolve, ms);
    t.unref?.();
  });
}

/**
 * Concurrency-limiting HTTP middleware capping simultaneous in-flight requests per key using
 * semaphore permits. Rejects excess concurrent requests with HTTP 429 and `X-Concurrency-Limit`.
 */
export function concurrencyLimit(options: ConcurrencyLimitOptions): Middleware {
  if (options.maxConcurrent <= 0) {
    throw new Error(`maxConcurrent must be positive, got ${options.maxConcurrent}`);
  }
  const backing: CacheStore | CacheRepository = options.cache ?? new MemoryCacheStore();
  const leaseSeconds = options.leaseSeconds ?? 60;
  const maxWaitMs = options.maxWaitMs ?? 0;

  return async (req, next) => {
    const prefix = options.bucket
      ? `concurrency:bucket:${options.bucket}`
      : `concurrency:max:${options.maxConcurrent}`;
    const key = options.keyGenerator
      ? `${prefix}:${options.keyGenerator(req)}`
      : options.global
        ? `${prefix}:global`
        : `${prefix}:ip:${req.remoteAddress ?? "anonymous"}`;

    const tryAcquire = async (): Promise<SemaphorePermit | undefined> => {
      if (backing instanceof CacheRepository) {
        return backing.acquireSemaphore(key, options.maxConcurrent, leaseSeconds);
      }
      if (!backing.acquireSemaphore) {
        throw new Error("concurrencyLimit() requires a CacheStore supporting acquireSemaphore().");
      }
      return backing.acquireSemaphore(key, options.maxConcurrent, leaseSeconds);
    };

    let permit = await tryAcquire();
    if (!permit && maxWaitMs > 0) {
      const deadline = Date.now() + maxWaitMs;
      while (!permit && Date.now() < deadline) {
        await sleepMs(Math.min(15, Math.max(1, deadline - Date.now())));
        permit = await tryAcquire();
      }
    }

    if (!permit) {
      throw new TooManyAttemptsException(options.maxConcurrent, 1, "Too Many Concurrent Requests", [
        { name: "X-Concurrency-Limit", value: String(options.maxConcurrent) },
      ]);
    }

    try {
      const res = await next(req);
      return res.withHeader("X-Concurrency-Limit", String(options.maxConcurrent));
    } finally {
      await permit.release();
    }
  };
}
