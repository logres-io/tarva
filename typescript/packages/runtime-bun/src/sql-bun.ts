import { getHttpWorkerInfo, splitPoolSize } from "@tarvajs/core";
import {
  Database,
  normalizeSqlParam,
  TransactionGate,
  translatePlaceholders,
  type SqlDialect,
  type SqlDriver,
  type SqlExecResult,
  type SqlRow,
  type SqlTransaction,
  type SqlValue,
} from "@tarvajs/database";

interface BunSqliteStatement {
  all(...params: unknown[]): SqlRow[];
  run(...params: unknown[]): { changes: number; lastInsertRowid: number | bigint };
}

interface BunSqliteDb {
  exec(sql: string): void;
  query(sql: string): BunSqliteStatement;
  close(): void;
}

class BunSqliteTx implements SqlTransaction {
  readonly dialect: SqlDialect = "sqlite";
  private closed = false;

  constructor(
    private readonly sqlite: BunSqliteDb,
    private readonly leave: () => void,
  ) {}

  async query(sql: string, params: readonly SqlValue[] = []): Promise<readonly SqlRow[]> {
    const stmt = this.sqlite.query(sql);
    const bound = params.map((p) => normalizeSqlParam("sqlite", p));
    return stmt.all(...bound).map((r) => ({ ...r }));
  }

  async execute(sql: string, params: readonly SqlValue[] = []): Promise<SqlExecResult> {
    const stmt = this.sqlite.query(sql);
    const bound = params.map((p) => normalizeSqlParam("sqlite", p));
    const res = stmt.run(...bound);
    return {
      affectedRows: Number(res.changes),
      lastInsertRowid: res.lastInsertRowid,
    };
  }

  async commit(): Promise<void> {
    if (!this.closed) {
      this.sqlite.exec("COMMIT");
      this.closed = true;
      this.leave();
    }
  }

  async rollback(): Promise<void> {
    if (!this.closed) {
      this.closed = true;
      try {
        this.sqlite.exec("ROLLBACK");
      } finally {
        this.leave();
      }
    }
  }

  async savepoint(name: string): Promise<void> {
    this.sqlite.exec(`SAVEPOINT "${name}"`);
  }

  async releaseSavepoint(name: string): Promise<void> {
    this.sqlite.exec(`RELEASE SAVEPOINT "${name}"`);
  }

  async rollbackToSavepoint(name: string): Promise<void> {
    this.sqlite.exec(`ROLLBACK TO SAVEPOINT "${name}"`);
  }
}

class BunSqliteDriver implements SqlDriver {
  readonly dialect: SqlDialect = "sqlite";
  readonly engine = "bun:sqlite";

  private readonly gate = new TransactionGate();

  constructor(private readonly sqlite: BunSqliteDb) {}

  async query(sql: string, params: readonly SqlValue[] = []): Promise<readonly SqlRow[]> {
    const stmt = this.sqlite.query(sql);
    const bound = params.map((p) => normalizeSqlParam("sqlite", p));
    return stmt.all(...bound).map((r) => ({ ...r }));
  }

  async execute(sql: string, params: readonly SqlValue[] = []): Promise<SqlExecResult> {
    while (this.gate.busy) await this.gate.busy;
    const stmt = this.sqlite.query(sql);
    const bound = params.map((p) => normalizeSqlParam("sqlite", p));
    const res = stmt.run(...bound);
    return {
      affectedRows: Number(res.changes),
      lastInsertRowid: res.lastInsertRowid,
    };
  }

  async beginTransaction(): Promise<SqlTransaction> {
    const leave = await this.gate.enter();
    try {
      this.sqlite.exec("BEGIN IMMEDIATE");
      return new BunSqliteTx(this.sqlite, leave);
    } catch (err) {
      leave();
      throw err;
    }
  }

  async close(): Promise<void> {
    this.sqlite.close();
  }
}

/** Opens a SQLite database using Bun's native Zig `bun:sqlite` driver. */
export async function openSqliteDriver(filename = ":memory:"): Promise<SqlDriver> {
  const modName = "bun:sqlite";
  const mod = (await import(modName)) as {
    Database: new (path: string, opts?: { create?: boolean }) => BunSqliteDb;
  };
  const cleanPath = filename.startsWith("sqlite:") ? filename.slice("sqlite:".length) : filename;
  const db = new mod.Database(cleanPath || ":memory:", { create: true });
  db.exec("PRAGMA foreign_keys = ON;");
  if (cleanPath && cleanPath !== ":memory:") {
    db.exec("PRAGMA journal_mode = WAL; PRAGMA busy_timeout = 5000;");
  }
  return new BunSqliteDriver(db);
}

interface BunSqlResult extends Array<SqlRow> {
  count?: number;
  affectedRows?: number;
  lastInsertRowid?: number | bigint;
}

interface BunSqlConnection {
  unsafe(sql: string, params?: unknown[]): Promise<BunSqlResult>;
  release?(): void;
}

interface BunSqlClient extends BunSqlConnection {
  reserve(): Promise<BunSqlConnection>;
  close(): Promise<void>;
}

class BunNativeSqlTx implements SqlTransaction {
  private released = false;

  constructor(
    readonly dialect: SqlDialect,
    private readonly conn: BunSqlConnection,
  ) {}

  async query(sql: string, params: readonly SqlValue[] = []): Promise<readonly SqlRow[]> {
    const targetSql = translatePlaceholders(this.dialect, sql);
    const bound = params.map((p) => normalizeSqlParam(this.dialect, p));
    const rows = await this.conn.unsafe(targetSql, bound);
    return Array.from(rows, (r) => ({ ...r }));
  }

  async execute(sql: string, params: readonly SqlValue[] = []): Promise<SqlExecResult> {
    const targetSql = translatePlaceholders(this.dialect, sql);
    const bound = params.map((p) => normalizeSqlParam(this.dialect, p));
    const rows = await this.conn.unsafe(targetSql, bound);
    return {
      affectedRows: rows.affectedRows ?? rows.count ?? rows.length,
      lastInsertRowid: rows.lastInsertRowid,
    };
  }

  async commit(): Promise<void> {
    if (!this.released) {
      this.released = true;
      try {
        await this.conn.unsafe("COMMIT");
      } finally {
        this.conn.release?.();
      }
    }
  }

  async rollback(): Promise<void> {
    if (!this.released) {
      this.released = true;
      try {
        await this.conn.unsafe("ROLLBACK");
      } finally {
        this.conn.release?.();
      }
    }
  }

  async savepoint(name: string): Promise<void> {
    const q = this.dialect === "mysql" ? `\`${name}\`` : `"${name}"`;
    await this.conn.unsafe(`SAVEPOINT ${q}`);
  }

  async releaseSavepoint(name: string): Promise<void> {
    const q = this.dialect === "mysql" ? `\`${name}\`` : `"${name}"`;
    await this.conn.unsafe(`RELEASE SAVEPOINT ${q}`);
  }

  async rollbackToSavepoint(name: string): Promise<void> {
    const q = this.dialect === "mysql" ? `\`${name}\`` : `"${name}"`;
    await this.conn.unsafe(`ROLLBACK TO SAVEPOINT ${q}`);
  }
}

class BunNativeSqlDriver implements SqlDriver {
  readonly engine = "Bun.SQL";

  constructor(
    readonly dialect: SqlDialect,
    private readonly client: BunSqlClient,
  ) {}

  async query(sql: string, params: readonly SqlValue[] = []): Promise<readonly SqlRow[]> {
    const targetSql = translatePlaceholders(this.dialect, sql);
    const bound = params.map((p) => normalizeSqlParam(this.dialect, p));
    const rows = await this.client.unsafe(targetSql, bound);
    return Array.from(rows, (r) => ({ ...r }));
  }

  async execute(sql: string, params: readonly SqlValue[] = []): Promise<SqlExecResult> {
    const targetSql = translatePlaceholders(this.dialect, sql);
    const bound = params.map((p) => normalizeSqlParam(this.dialect, p));
    const rows = await this.client.unsafe(targetSql, bound);
    return {
      affectedRows: rows.affectedRows ?? rows.count ?? rows.length,
      lastInsertRowid: rows.lastInsertRowid,
    };
  }

  async beginTransaction(): Promise<SqlTransaction> {
    const conn = await this.client.reserve();
    try {
      await conn.unsafe(this.dialect === "mysql" ? "START TRANSACTION" : "BEGIN");
      return new BunNativeSqlTx(this.dialect, conn);
    } catch (err) {
      conn.release?.();
      throw err;
    }
  }

  async close(): Promise<void> {
    await this.client.close();
  }
}

export interface OpenDatabaseOptions {
  /** Override connection pool size (bypasses `DB_MAX_CONNECTIONS` and automatic worker pool splitting). */
  maxConnections?: number;
}

function resolvePoolMax(maxConnections?: number): number {
  if (maxConnections !== undefined) {
    return Math.max(1, Math.floor(maxConnections));
  }
  const envMax = Number(process.env["DB_MAX_CONNECTIONS"] ?? 16);
  const baseMax = Number.isFinite(envMax) && envMax > 0 ? Math.floor(envMax) : 16;
  const workerInfo = getHttpWorkerInfo();
  if (
    workerInfo.isWorker &&
    workerInfo.workerCount > 1 &&
    process.env["TARVA_DB_POOL_SPLIT"] !== "false"
  ) {
    return splitPoolSize(baseMax, workerInfo.workerCount);
  }
  return baseMax;
}

function createBunSql(dialect: SqlDialect, url: string, maxConnections?: number): SqlDriver {
  const bunGlobal = (globalThis as unknown as {
    Bun?: { SQL?: new (opts: string | { url: string; max?: number }) => BunSqlClient };
  }).Bun;
  if (!bunGlobal?.SQL) {
    throw new Error("Bun.SQL is not available in this runtime.");
  }
  const max = resolvePoolMax(maxConnections);
  return new BunNativeSqlDriver(dialect, new bunGlobal.SQL({ url, max }));
}

export async function openPostgresDriver(url: string, maxConnections?: number): Promise<SqlDriver> {
  return createBunSql("postgres", url, maxConnections);
}

export async function openMysqlDriver(url: string, maxConnections?: number): Promise<SqlDriver> {
  return createBunSql("mysql", url, maxConnections);
}

export async function openSqlDriver(
  url: string,
  options?: OpenDatabaseOptions,
): Promise<SqlDriver> {
  if (url.startsWith("postgres://") || url.startsWith("postgresql://")) {
    return openPostgresDriver(url, options?.maxConnections);
  }
  if (url.startsWith("mysql://") || url.startsWith("mariadb://")) {
    return openMysqlDriver(url, options?.maxConnections);
  }
  return openSqliteDriver(url);
}

export async function openSqlite(filename = ":memory:"): Promise<Database> {
  return new Database(await openSqliteDriver(filename));
}

export async function openDatabase(
  url: string,
  options?: OpenDatabaseOptions,
): Promise<Database> {
  return new Database(await openSqlDriver(url, options));
}
