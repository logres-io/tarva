import { AsyncLocalStorage } from "node:async_hooks";
import { Current, ServiceKey, type Middleware } from "@tarvajs/core";
import type {
  SqlDialect,
  SqlDriver,
  SqlExecResult,
  SqlExecutor,
  SqlRow,
  SqlTransaction,
  SqlValue,
} from "./driver.js";
import { QueryBuilder } from "./query-builder.js";

export type AfterCommitCallback = () => void | Promise<void>;

export interface TransactionRetryOptions {
  /** Base delay in milliseconds before retrying (default `25`). */
  readonly baseDelayMs?: number;
  /** Maximum backoff delay in milliseconds (default `500`). */
  readonly maxDelayMs?: number;
  /** Jitter factor in `[0, 1]` applied to backoff delay (default `0.25`; set `0` for deterministic delay). */
  readonly jitter?: number;
  /** Optional custom retry predicate overriding the default transient error detector. */
  readonly isRetryable?: (error: unknown) => boolean;
  /** Optional hook invoked before sleeping and retrying. */
  readonly onRetry?: (attempt: number, error: unknown, delayMs: number) => void;
}

interface TxScope {
  readonly db: Database;
  readonly tx: SqlTransaction;
  /** Names the savepoints of one transaction, at every depth. */
  readonly savepoints: { count: number };
  /** The nested transaction running in this scope; the next one waits for it. */
  nested: Promise<unknown>;
  readonly afterCommitCallbacks: AfterCommitCallback[];
}

interface StickyScope {
  written: boolean;
}

const GLOBAL_TX_KEY = Symbol.for("tarva.db.tx");
const GLOBAL_CONN_KEY = Symbol.for("tarva.db.conn");
const GLOBAL_STICKY_KEY = Symbol.for("tarva.db.sticky");
const gDb = globalThis as Record<symbol, unknown>;
const TX_STORAGE: AsyncLocalStorage<TxScope> =
  (gDb[GLOBAL_TX_KEY] as AsyncLocalStorage<TxScope> | undefined) ??
  ((gDb[GLOBAL_TX_KEY] = new AsyncLocalStorage<TxScope>()) as AsyncLocalStorage<TxScope>);
const CONN_NAME_STORAGE: AsyncLocalStorage<string> =
  (gDb[GLOBAL_CONN_KEY] as AsyncLocalStorage<string> | undefined) ??
  ((gDb[GLOBAL_CONN_KEY] = new AsyncLocalStorage<string>()) as AsyncLocalStorage<string>);
const STICKY_STORAGE: AsyncLocalStorage<StickyScope> =
  (gDb[GLOBAL_STICKY_KEY] as AsyncLocalStorage<StickyScope> | undefined) ??
  ((gDb[GLOBAL_STICKY_KEY] = new AsyncLocalStorage<StickyScope>()) as AsyncLocalStorage<StickyScope>);

/**
 * Runs `fn` inside a sticky read-after-write scope (`DB_STICKY`).
 * After any write (or transaction start) on a read/write split `Database` inside this scope,
 * subsequent reads within the same async scope automatically route to the primary connection.
 */
export async function withStickyScope<T>(fn: () => T | Promise<T>): Promise<T> {
  return STICKY_STORAGE.run({ written: false }, fn);
}

/**
 * HTTP middleware binding a per-request sticky read-after-write scope (`DB_STICKY`).
 * When `enabled` is `false`, passes requests straight through without binding a sticky scope.
 */
export function stickyMiddleware(enabled = true): Middleware {
  if (!enabled) {
    return (request, next) => next(request);
  }
  return (request, next) => STICKY_STORAGE.run({ written: false }, () => next(request));
}

const TRANSIENT_CODES = new Set<string>([
  "40001", // PostgreSQL serialization_failure
  "40P01", // PostgreSQL deadlock_detected
  "SQLITE_BUSY",
  "SQLITE_BUSY_RECOVERY",
  "SQLITE_BUSY_SNAPSHOT",
  "SQLITE_LOCKED",
  "1213", // MySQL ER_LOCK_DEADLOCK
  "ER_LOCK_DEADLOCK",
  "1205", // MySQL ER_LOCK_WAIT_TIMEOUT
  "ER_LOCK_WAIT_TIMEOUT",
]);

const TRANSIENT_ERRNOS = new Set<number>([
  1213, // MySQL deadlock
  1205, // MySQL lock wait timeout
]);

const TRANSIENT_SQLITE_ERRCODES = new Set<number>([
  5, // SQLITE_BUSY
  6, // SQLITE_LOCKED
]);

const TRANSIENT_MESSAGE_RE =
  /SQLITE_BUSY|SQLITE_LOCKED|database is locked|database table is locked|deadlock detected|deadlock found|could not serialize access|serialization failure|lock wait timeout|\b40001\b|\b40P01\b/i;

/** Whether the database undid this statement to end a deadlock. */
function isDeadlock(error: unknown): boolean {
  for (let e = error, depth = 0; e && typeof e === "object" && depth < 6; depth++) {
    const { code, errno, cause } = e as Record<string, unknown>;
    if ([code, errno].some((c) => c === "40P01" || c === "ER_LOCK_DEADLOCK" || Number(c) === 1213)) return true;
    e = cause;
  }
  return false;
}

/**
 * Returns `true` when `error` (or its `.cause` chain) represents a transient serialization,
 * deadlock, or SQLite busy error suitable for transaction retry.
 */
export function isTransientTransactionError(error: unknown): boolean {
  let current: unknown = error;
  for (let depth = 0; depth < 6 && current !== null && current !== undefined; depth++) {
    if (typeof current === "object") {
      const rec = current as Record<string, unknown>;
      const code = rec["code"];
      if (typeof code === "string" && TRANSIENT_CODES.has(code.toUpperCase())) return true;
      if (typeof code === "number" && (TRANSIENT_ERRNOS.has(code) || TRANSIENT_SQLITE_ERRCODES.has(code))) {
        return true;
      }
      const sqlState = rec["sqlState"] ?? rec["sqlstate"];
      if (typeof sqlState === "string" && TRANSIENT_CODES.has(sqlState.toUpperCase())) return true;
      const errno = rec["errno"];
      if (typeof errno === "number" && TRANSIENT_ERRNOS.has(errno)) return true;
      const errcode = rec["errcode"];
      if (typeof errcode === "number" && TRANSIENT_SQLITE_ERRCODES.has(errcode)) return true;
      const message = rec["message"];
      if (typeof message === "string" && TRANSIENT_MESSAGE_RE.test(message)) return true;
      current = rec["cause"];
    } else if (typeof current === "string") {
      return TRANSIENT_MESSAGE_RE.test(current);
    } else {
      break;
    }
  }
  return false;
}

export interface DatabaseOptions {
  readonly primary: SqlDriver;
  readonly readReplica?: SqlDriver;
  readonly name?: string;
  /**
   * Enables read-after-write stickiness inside `withStickyScope(...)` / `stickyMiddleware()`
   * scopes (default `true`). Set to `false` to disable sticky primary routing.
   */
  readonly sticky?: boolean;
}

export interface QueryLogEntry {
  readonly sql: string;
  readonly params: readonly SqlValue[];
  readonly durationMs: number;
  readonly connection: string;
}

export class Database {
  readonly name: string;
  readonly primary: SqlDriver;
  readonly readReplica: SqlDriver | undefined;
  readonly dialect: SqlDialect;
  readonly sticky: boolean;
  private queryListener: ((entry: QueryLogEntry) => void) | undefined;

  constructor(driverOrOptions: SqlDriver | DatabaseOptions) {
    if ("primary" in driverOrOptions) {
      this.primary = driverOrOptions.primary;
      this.readReplica = driverOrOptions.readReplica;
      this.name = driverOrOptions.name ?? "default";
      this.sticky = driverOrOptions.sticky ?? true;
    } else {
      this.primary = driverOrOptions;
      this.name = "default";
      this.sticky = true;
    }
    this.dialect = this.primary.dialect;
  }

  onQuery(listener: ((entry: QueryLogEntry) => void) | undefined): void {
    this.queryListener = listener;
  }

  private activeTx(): TxScope | undefined {
    const scope = TX_STORAGE.getStore();
    return scope && scope.db === this ? scope : undefined;
  }

  inTransaction(): boolean {
    return this.activeTx() !== undefined;
  }

  private markStickyWritten(): void {
    if (!this.sticky) return;
    const scope = STICKY_STORAGE.getStore();
    if (scope) {
      scope.written = true;
    }
  }

  private pickExecutor(forWrite: boolean): SqlExecutor {
    const tx = this.activeTx();
    if (tx) return tx.tx;
    if (!forWrite && this.readReplica) {
      if (this.sticky && STICKY_STORAGE.getStore()?.written) {
        return this.primary;
      }
      return this.readReplica;
    }
    return this.primary;
  }

  async query(sql: string, params: readonly SqlValue[] = []): Promise<readonly SqlRow[]> {
    const executor = this.pickExecutor(false);
    const start = performance.now();
    const rows = await executor.query(sql, params);
    this.queryListener?.({
      sql,
      params,
      durationMs: performance.now() - start,
      connection: this.name,
    });
    return rows;
  }

  async queryPrimary(sql: string, params: readonly SqlValue[] = []): Promise<readonly SqlRow[]> {
    const executor = this.pickExecutor(true);
    const start = performance.now();
    const rows = await executor.query(sql, params);
    this.queryListener?.({
      sql,
      params,
      durationMs: performance.now() - start,
      connection: this.name,
    });
    return rows;
  }

  /**
   * Runs an insert, update or delete outside a transaction again when the database undid it to end
   * a deadlock, up to 5 times.
   */
  private async withoutDeadlock<T>(sql: string, run: () => Promise<T>): Promise<T> {
    for (let attempt = 1; ; attempt++) {
      try {
        return await run();
      } catch (error) {
        if (attempt === 5 || this.inTransaction() || !isDeadlock(error)) throw error;
        if (!/^\s*(insert|update|delete|replace)\b/i.test(sql)) throw error;
        const wait = 1 + Math.random() * 5 * 2 ** attempt;
        await new Promise<void>((resolve) => setTimeout(resolve, wait));
      }
    }
  }

  async execute(sql: string, params: readonly SqlValue[] = []): Promise<SqlExecResult> {
    this.markStickyWritten();
    const executor = this.pickExecutor(true);
    const start = performance.now();
    const res = await this.withoutDeadlock(sql, () => executor.execute(sql, params));
    this.queryListener?.({
      sql,
      params,
      durationMs: performance.now() - start,
      connection: this.name,
    });
    return res;
  }

  /**
   * Executes `fn` inside a database transaction (or a nested savepoint if already
   * inside a transaction). Any `afterCommit` hooks run only after the outermost
   * transaction commits successfully.
   */
  async transaction<T>(fn: () => Promise<T>): Promise<T> {
    this.markStickyWritten();
    const existing = this.activeTx();
    if (existing) {
      // Savepoints nest: releasing one ends those made after it, so side by side they would clash.
      const run = existing.nested.then(() => this.savepoint(existing, fn));
      existing.nested = run.catch(() => {});
      return run;
    }

    const tx = await this.primary.beginTransaction();
    const scope: TxScope = {
      db: this,
      tx,
      savepoints: { count: 0 },
      nested: Promise.resolve(),
      afterCommitCallbacks: [],
    };

    let result: T;
    try {
      result = await TX_STORAGE.run(scope, fn);
      await tx.commit();
    } catch (err) {
      try {
        await tx.rollback();
      } catch {
        // Prefer original failure if rollback also errors.
      }
      throw err;
    }

    for (const cb of scope.afterCommitCallbacks) {
      await cb();
    }
    return result;
  }

  private async savepoint<T>(outer: TxScope, fn: () => Promise<T>): Promise<T> {
    const { tx } = outer;
    const name = `tarva_sp_${++outer.savepoints.count}`;
    await tx.savepoint(name);
    try {
      const result = await TX_STORAGE.run({ ...outer, nested: Promise.resolve() }, fn);
      await tx.releaseSavepoint(name);
      return result;
    } catch (err) {
      await tx.rollbackToSavepoint(name);
      throw err;
    }
  }

  /**
   * Executes `fn` inside a transaction, retrying up to `maxAttempts` times when a
   * transient serialization failure, deadlock, or SQLite busy error occurs
   * (`40001`, `40P01`, `SQLITE_BUSY`, MySQL `1213`). Inside another transaction it runs once,
   * since only the outermost transaction can be retried.
   */
  async transactionWithAttempts<T>(
    maxAttempts: number,
    fn: () => Promise<T>,
    opts?: TransactionRetryOptions,
  ): Promise<T> {
    const attempts = this.inTransaction() ? 1 : Math.max(1, Math.floor(maxAttempts));
    const baseDelayMs = Math.max(0, opts?.baseDelayMs ?? 25);
    const maxDelayMs = Math.max(baseDelayMs, opts?.maxDelayMs ?? 500);
    const jitter = Math.min(1, Math.max(0, opts?.jitter ?? 0.25));
    const isRetryable = opts?.isRetryable ?? isTransientTransactionError;

    let lastError: unknown;
    for (let attempt = 1; attempt <= attempts; attempt++) {
      try {
        return await this.transaction(fn);
      } catch (err) {
        lastError = err;
        if (attempt >= attempts || !isRetryable(err)) {
          throw err;
        }
        const expDelay = Math.min(maxDelayMs, baseDelayMs * 2 ** (attempt - 1));
        const delayMs =
          expDelay > 0 && jitter > 0
            ? Math.round(expDelay * (1 - jitter + Math.random() * jitter))
            : expDelay;
        opts?.onRetry?.(attempt, err, delayMs);
        if (delayMs > 0) {
          await new Promise<void>((resolve) => setTimeout(resolve, delayMs));
        }
      }
    }
    throw lastError;
  }

  /**
   * Registers a callback to run immediately if no transaction is active, or
   * right after the outermost active transaction commits.
   */
  async afterCommit(cb: AfterCommitCallback): Promise<void> {
    const existing = this.activeTx();
    if (existing) {
      existing.afterCommitCallbacks.push(cb);
    } else {
      await cb();
    }
  }

  table<T extends SqlRow = SqlRow>(tableName: string): QueryBuilder<T> {
    return new QueryBuilder<T>(this, tableName);
  }

  async close(): Promise<void> {
    await this.primary.close();
    if (this.readReplica && this.readReplica !== this.primary) {
      await this.readReplica.close();
    }
  }
}

export class DatabaseManager {
  private readonly connections = new Map<string, Database>();
  private defaultName: string;

  constructor(defaultDb: Database, name = defaultDb.name) {
    this.defaultName = name;
    this.connections.set(name, defaultDb);
  }

  add(name: string, db: Database): this {
    this.connections.set(name, db);
    return this;
  }

  connection(name?: string): Database {
    const target = name ?? CONN_NAME_STORAGE.getStore() ?? this.defaultName;
    const db = this.connections.get(target);
    if (!db) {
      throw new Error(`Database connection "${target}" is not configured.`);
    }
    return db;
  }

  async using<T>(name: string, fn: () => Promise<T>): Promise<T> {
    if (!this.connections.has(name)) {
      throw new Error(`Database connection "${name}" is not configured.`);
    }
    return CONN_NAME_STORAGE.run(name, fn);
  }

  async close(): Promise<void> {
    const seen = new Set<Database>();
    for (const db of this.connections.values()) {
      if (!seen.has(db)) {
        seen.add(db);
        await db.close();
      }
    }
  }
}

export const DB_KEY = ServiceKey.create<DatabaseManager>("tarva.db");

export const DB = {
  manager(): DatabaseManager {
    return Current.service(DB_KEY);
  },
  connection(name?: string): Database {
    return DB.manager().connection(name);
  },
  current(): Database {
    return DB.connection();
  },
  table<T extends SqlRow = SqlRow>(tableName: string): QueryBuilder<T> {
    return DB.current().table<T>(tableName);
  },
  query(sql: string, params?: readonly SqlValue[]): Promise<readonly SqlRow[]> {
    return DB.current().query(sql, params);
  },
  execute(sql: string, params?: readonly SqlValue[]): Promise<SqlExecResult> {
    return DB.current().execute(sql, params);
  },
  transaction<T>(fn: () => Promise<T>): Promise<T> {
    return DB.current().transaction(fn);
  },
  transactionWithAttempts<T>(
    maxAttempts: number,
    fn: () => Promise<T>,
    opts?: TransactionRetryOptions,
  ): Promise<T> {
    return DB.current().transactionWithAttempts(maxAttempts, fn, opts);
  },
  withStickyScope,
  stickyMiddleware,
  afterCommit(cb: AfterCommitCallback): Promise<void> {
    return DB.current().afterCommit(cb);
  },
  using<T>(name: string, fn: () => Promise<T>): Promise<T> {
    return DB.manager().using(name, fn);
  },
} as const;
