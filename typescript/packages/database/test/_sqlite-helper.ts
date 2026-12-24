import {
  Database,
  normalizeSqlParam,
  type SqlDialect,
  type SqlDriver,
  type SqlExecResult,
  type SqlRow,
  type SqlTransaction,
  type SqlValue,
} from "@tarvajs/database";

interface RawSqliteStmt {
  all(...params: unknown[]): SqlRow[];
  run(...params: unknown[]): { changes: number | bigint; lastInsertRowid?: number | bigint };
}

interface RawSqliteHandle {
  exec(sql: string): void;
  prepare(sql: string): RawSqliteStmt;
  close(): void;
}

class DualSqliteTx implements SqlTransaction {
  readonly dialect: SqlDialect = "sqlite";
  private closed = false;
  private readonly handle: RawSqliteHandle;

  constructor(handle: RawSqliteHandle) {
    this.handle = handle;
  }

  async query(sql: string, params: readonly SqlValue[] = []): Promise<readonly SqlRow[]> {
    const stmt = this.handle.prepare(sql);
    const bound = params.map((p) => normalizeSqlParam("sqlite", p));
    return stmt.all(...bound).map((r) => ({ ...r }));
  }

  async execute(sql: string, params: readonly SqlValue[] = []): Promise<SqlExecResult> {
    const stmt = this.handle.prepare(sql);
    const bound = params.map((p) => normalizeSqlParam("sqlite", p));
    const res = stmt.run(...bound);
    return {
      affectedRows: Number(res.changes),
      lastInsertRowid: res.lastInsertRowid,
    };
  }

  async commit(): Promise<void> {
    if (!this.closed) {
      this.closed = true;
      this.handle.exec("COMMIT");
    }
  }

  async rollback(): Promise<void> {
    if (!this.closed) {
      this.closed = true;
      this.handle.exec("ROLLBACK");
    }
  }

  async savepoint(name: string): Promise<void> {
    this.handle.exec(`SAVEPOINT "${name}"`);
  }

  async releaseSavepoint(name: string): Promise<void> {
    this.handle.exec(`RELEASE SAVEPOINT "${name}"`);
  }

  async rollbackToSavepoint(name: string): Promise<void> {
    this.handle.exec(`ROLLBACK TO SAVEPOINT "${name}"`);
  }
}

class DualSqliteDriver implements SqlDriver {
  readonly dialect: SqlDialect = "sqlite";
  private readonly handle: RawSqliteHandle;
  readonly engine: string;

  constructor(handle: RawSqliteHandle, engine: string) {
    this.handle = handle;
    this.engine = engine;
  }

  async query(sql: string, params: readonly SqlValue[] = []): Promise<readonly SqlRow[]> {
    const stmt = this.handle.prepare(sql);
    const bound = params.map((p) => normalizeSqlParam("sqlite", p));
    return stmt.all(...bound).map((r) => ({ ...r }));
  }

  async execute(sql: string, params: readonly SqlValue[] = []): Promise<SqlExecResult> {
    const stmt = this.handle.prepare(sql);
    const bound = params.map((p) => normalizeSqlParam("sqlite", p));
    const res = stmt.run(...bound);
    return {
      affectedRows: Number(res.changes),
      lastInsertRowid: res.lastInsertRowid,
    };
  }

  async beginTransaction(): Promise<SqlTransaction> {
    this.handle.exec("BEGIN IMMEDIATE");
    return new DualSqliteTx(this.handle);
  }

  async close(): Promise<void> {
    this.handle.close();
  }
}

export async function openTestSqliteDriver(filename = ":memory:"): Promise<SqlDriver> {
  const isBun = typeof (globalThis as Record<string, unknown>)["Bun"] !== "undefined";
  if (isBun) {
    const modName = "bun:sqlite";
    const mod = (await import(modName)) as {
      Database: new (path: string, opts?: { create?: boolean }) => {
        exec(sql: string): void;
        query(sql: string): RawSqliteStmt;
        close(): void;
      };
    };
    const sqlite = new mod.Database(filename, { create: true });
    const handle: RawSqliteHandle = {
      exec: (sql) => sqlite.exec(sql),
      prepare: (sql) => sqlite.query(sql),
      close: () => sqlite.close(),
    };
    return new DualSqliteDriver(handle, "bun:sqlite");
  }

  const modName = "node:sqlite";
  const mod = (await import(modName)) as {
    DatabaseSync: new (path: string) => RawSqliteHandle;
  };
  const sqlite = new mod.DatabaseSync(filename);
  return new DualSqliteDriver(sqlite, "node:sqlite");
}

export async function openTestSqlite(filename = ":memory:"): Promise<Database> {
  return new Database(await openTestSqliteDriver(filename));
}

export interface RecordedCall {
  readonly kind: "query" | "execute" | "begin" | "commit" | "rollback";
  readonly sql?: string;
  readonly params?: readonly SqlValue[];
}

export function createMockDriver(
  dialect: SqlDialect,
  opts: {
    onQuery?: (sql: string, params: readonly SqlValue[]) => readonly SqlRow[] | Promise<readonly SqlRow[]>;
    onExecute?: (sql: string, params: readonly SqlValue[]) => SqlExecResult | Promise<SqlExecResult>;
    onBegin?: () => void | Promise<void>;
  } = {},
): { driver: SqlDriver; calls: RecordedCall[] } {
  const calls: RecordedCall[] = [];

  const driver: SqlDriver = {
    dialect,
    engine: `mock:${dialect}`,
    async query(sql: string, params: readonly SqlValue[] = []): Promise<readonly SqlRow[]> {
      calls.push({ kind: "query", sql, params });
      return opts.onQuery ? await opts.onQuery(sql, params) : [];
    },
    async execute(sql: string, params: readonly SqlValue[] = []): Promise<SqlExecResult> {
      calls.push({ kind: "execute", sql, params });
      return opts.onExecute ? await opts.onExecute(sql, params) : { affectedRows: 1 };
    },
    async beginTransaction(): Promise<SqlTransaction> {
      calls.push({ kind: "begin" });
      if (opts.onBegin) await opts.onBegin();
      const tx: SqlTransaction = {
        dialect,
        query: (sql, params = []) => driver.query(sql, params),
        execute: (sql, params = []) => driver.execute(sql, params),
        async commit(): Promise<void> {
          calls.push({ kind: "commit" });
        },
        async rollback(): Promise<void> {
          calls.push({ kind: "rollback" });
        },
        async savepoint(): Promise<void> {},
        async releaseSavepoint(): Promise<void> {},
        async rollbackToSavepoint(): Promise<void> {},
      };
      return tx;
    },
    async close(): Promise<void> {},
  };

  return { driver, calls };
}
