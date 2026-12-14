import { AsyncLocalStorage } from "node:async_hooks";
import { Current, ServiceKey } from "@seroni/core";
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

interface TxScope {
  readonly db: Database;
  readonly tx: SqlTransaction;
  depth: number;
  readonly afterCommitCallbacks: AfterCommitCallback[];
}

const GLOBAL_TX_KEY = Symbol.for("seroni.db.tx");
const GLOBAL_CONN_KEY = Symbol.for("seroni.db.conn");
const gDb = globalThis as Record<symbol, unknown>;
const TX_STORAGE: AsyncLocalStorage<TxScope> =
  (gDb[GLOBAL_TX_KEY] as AsyncLocalStorage<TxScope> | undefined) ??
  ((gDb[GLOBAL_TX_KEY] = new AsyncLocalStorage<TxScope>()) as AsyncLocalStorage<TxScope>);
const CONN_NAME_STORAGE: AsyncLocalStorage<string> =
  (gDb[GLOBAL_CONN_KEY] as AsyncLocalStorage<string> | undefined) ??
  ((gDb[GLOBAL_CONN_KEY] = new AsyncLocalStorage<string>()) as AsyncLocalStorage<string>);

export interface DatabaseOptions {
  readonly primary: SqlDriver;
  readonly readReplica?: SqlDriver;
  readonly name?: string;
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
  private queryListener: ((entry: QueryLogEntry) => void) | undefined;

  constructor(driverOrOptions: SqlDriver | DatabaseOptions) {
    if ("primary" in driverOrOptions) {
      this.primary = driverOrOptions.primary;
      this.readReplica = driverOrOptions.readReplica;
      this.name = driverOrOptions.name ?? "default";
    } else {
      this.primary = driverOrOptions;
      this.name = "default";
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

  private pickExecutor(forWrite: boolean): SqlExecutor {
    const tx = this.activeTx();
    if (tx) return tx.tx;
    if (!forWrite && this.readReplica) return this.readReplica;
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

  async execute(sql: string, params: readonly SqlValue[] = []): Promise<SqlExecResult> {
    const executor = this.pickExecutor(true);
    const start = performance.now();
    const res = await executor.execute(sql, params);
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
    const existing = this.activeTx();
    if (existing) {
      const spName = `seroni_sp_${++existing.depth}`;
      await existing.tx.savepoint(spName);
      try {
        const result = await fn();
        await existing.tx.releaseSavepoint(spName);
        return result;
      } catch (err) {
        await existing.tx.rollbackToSavepoint(spName);
        throw err;
      }
    }

    const tx = await this.primary.beginTransaction();
    const scope: TxScope = {
      db: this,
      tx,
      depth: 0,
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

export const DB_KEY = ServiceKey.create<DatabaseManager>("seroni.db");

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
  afterCommit(cb: AfterCommitCallback): Promise<void> {
    return DB.current().afterCommit(cb);
  },
  using<T>(name: string, fn: () => Promise<T>): Promise<T> {
    return DB.manager().using(name, fn);
  },
} as const;
