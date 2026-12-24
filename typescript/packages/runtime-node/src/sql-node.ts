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

interface NodeSqliteStatement {
  all(...params: unknown[]): SqlRow[];
  run(...params: unknown[]): { changes: number | bigint; lastInsertRowid?: number | bigint };
}

interface NodeSqliteDb {
  exec(sql: string): void;
  prepare(sql: string): NodeSqliteStatement;
  close(): void;
}

class NodeSqliteTx implements SqlTransaction {
  readonly dialect: SqlDialect = "sqlite";
  private closed = false;

  constructor(
    private readonly sqlite: NodeSqliteDb,
    private readonly leave: () => void,
  ) {}

  async query(sql: string, params: readonly SqlValue[] = []): Promise<readonly SqlRow[]> {
    const stmt = this.sqlite.prepare(sql);
    const bound = params.map((p) => normalizeSqlParam("sqlite", p));
    return stmt.all(...bound).map((r) => ({ ...r }));
  }

  async execute(sql: string, params: readonly SqlValue[] = []): Promise<SqlExecResult> {
    const stmt = this.sqlite.prepare(sql);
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

class NodeSqliteDriver implements SqlDriver {
  readonly dialect: SqlDialect = "sqlite";
  readonly engine = "node:sqlite";

  private readonly gate = new TransactionGate();

  constructor(private readonly sqlite: NodeSqliteDb) {}

  async query(sql: string, params: readonly SqlValue[] = []): Promise<readonly SqlRow[]> {
    const stmt = this.sqlite.prepare(sql);
    const bound = params.map((p) => normalizeSqlParam("sqlite", p));
    return stmt.all(...bound).map((r) => ({ ...r }));
  }

  async execute(sql: string, params: readonly SqlValue[] = []): Promise<SqlExecResult> {
    while (this.gate.busy) await this.gate.busy;
    const stmt = this.sqlite.prepare(sql);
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
      return new NodeSqliteTx(this.sqlite, leave);
    } catch (err) {
      leave();
      throw err;
    }
  }

  async close(): Promise<void> {
    this.sqlite.close();
  }
}

/** Opens a SQLite database using Node.js built-in `node:sqlite` (`DatabaseSync`). */
export async function openSqliteDriver(filename = ":memory:"): Promise<SqlDriver> {
  const modName = "node:sqlite";
  const mod = (await import(modName)) as {
    DatabaseSync: new (path: string) => NodeSqliteDb;
  };
  const cleanPath = filename.startsWith("sqlite:") ? filename.slice("sqlite:".length) : filename;
  const db = new mod.DatabaseSync(cleanPath || ":memory:");
  db.exec("PRAGMA foreign_keys = ON;");
  if (cleanPath && cleanPath !== ":memory:") {
    db.exec("PRAGMA journal_mode = WAL; PRAGMA busy_timeout = 5000;");
  }
  return new NodeSqliteDriver(db);
}

interface PostgresResult extends Array<SqlRow> {
  count?: number;
}

interface PostgresClient {
  unsafe(sql: string, params?: unknown[]): Promise<PostgresResult>;
  reserve(): Promise<PostgresClient & { release(): void }>;
  end(options?: { timeout?: number }): Promise<void>;
}

class NodePostgresTx implements SqlTransaction {
  readonly dialect: SqlDialect = "postgres";
  private released = false;

  constructor(private readonly conn: PostgresClient & { release(): void }) {}

  async query(sql: string, params: readonly SqlValue[] = []): Promise<readonly SqlRow[]> {
    const pgSql = translatePlaceholders("postgres", sql);
    const bound = params.map((p) => normalizeSqlParam("postgres", p));
    const rows = await this.conn.unsafe(pgSql, bound);
    return Array.from(rows, (r) => ({ ...r }));
  }

  async execute(sql: string, params: readonly SqlValue[] = []): Promise<SqlExecResult> {
    const pgSql = translatePlaceholders("postgres", sql);
    const bound = params.map((p) => normalizeSqlParam("postgres", p));
    const rows = await this.conn.unsafe(pgSql, bound);
    return { affectedRows: rows.count ?? rows.length };
  }

  async commit(): Promise<void> {
    if (!this.released) {
      this.released = true;
      try {
        await this.conn.unsafe("COMMIT");
      } finally {
        this.conn.release();
      }
    }
  }

  async rollback(): Promise<void> {
    if (!this.released) {
      this.released = true;
      try {
        await this.conn.unsafe("ROLLBACK");
      } finally {
        this.conn.release();
      }
    }
  }

  async savepoint(name: string): Promise<void> {
    await this.conn.unsafe(`SAVEPOINT "${name}"`);
  }

  async releaseSavepoint(name: string): Promise<void> {
    await this.conn.unsafe(`RELEASE SAVEPOINT "${name}"`);
  }

  async rollbackToSavepoint(name: string): Promise<void> {
    await this.conn.unsafe(`ROLLBACK TO SAVEPOINT "${name}"`);
  }
}

class NodePostgresDriver implements SqlDriver {
  readonly dialect: SqlDialect = "postgres";
  readonly engine = "postgres.js";

  constructor(private readonly client: PostgresClient) {}

  async query(sql: string, params: readonly SqlValue[] = []): Promise<readonly SqlRow[]> {
    const pgSql = translatePlaceholders("postgres", sql);
    const bound = params.map((p) => normalizeSqlParam("postgres", p));
    const rows = await this.client.unsafe(pgSql, bound);
    return Array.from(rows, (r) => ({ ...r }));
  }

  async execute(sql: string, params: readonly SqlValue[] = []): Promise<SqlExecResult> {
    const pgSql = translatePlaceholders("postgres", sql);
    const bound = params.map((p) => normalizeSqlParam("postgres", p));
    const rows = await this.client.unsafe(pgSql, bound);
    return { affectedRows: rows.count ?? rows.length };
  }

  async beginTransaction(): Promise<SqlTransaction> {
    const conn = await this.client.reserve();
    try {
      await conn.unsafe("BEGIN");
      return new NodePostgresTx(conn);
    } catch (err) {
      conn.release();
      throw err;
    }
  }

  async close(): Promise<void> {
    await this.client.end({ timeout: 5 });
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

/** Opens a PostgreSQL connection pool using `postgres` (`postgres.js`). */
export async function openPostgresDriver(url: string, maxConnections?: number): Promise<SqlDriver> {
  const modName = "postgres";
  const mod = (await import(modName)) as {
    default: (url: string, opts?: Record<string, unknown>) => PostgresClient;
  };
  const max = resolvePoolMax(maxConnections);
  const client = mod.default(url, { max, onnotice: () => {} });
  return new NodePostgresDriver(client);
}

interface MysqlConn {
  query(sql: string, params?: unknown[]): Promise<[unknown, unknown]>;
  release?(): void;
  end?(): Promise<void>;
  getConnection?(): Promise<MysqlConn>;
}

class NodeMysqlTx implements SqlTransaction {
  readonly dialect: SqlDialect = "mysql";
  private released = false;

  constructor(private readonly conn: MysqlConn) {}

  async query(sql: string, params: readonly SqlValue[] = []): Promise<readonly SqlRow[]> {
    const bound = params.map((p) => normalizeSqlParam("mysql", p));
    const [rows] = await this.conn.query(sql, bound);
    return Array.isArray(rows) ? (rows as SqlRow[]).map((r) => ({ ...r })) : [];
  }

  async execute(sql: string, params: readonly SqlValue[] = []): Promise<SqlExecResult> {
    const bound = params.map((p) => normalizeSqlParam("mysql", p));
    const [res] = await this.conn.query(sql, bound);
    const hdr = res as { affectedRows?: number; insertId?: number };
    return {
      affectedRows: hdr.affectedRows ?? 0,
      lastInsertRowid: hdr.insertId,
    };
  }

  async commit(): Promise<void> {
    if (!this.released) {
      this.released = true;
      try {
        await this.conn.query("COMMIT");
      } finally {
        this.conn.release?.();
      }
    }
  }

  async rollback(): Promise<void> {
    if (!this.released) {
      this.released = true;
      try {
        await this.conn.query("ROLLBACK");
      } finally {
        this.conn.release?.();
      }
    }
  }

  async savepoint(name: string): Promise<void> {
    await this.conn.query(`SAVEPOINT \`${name}\``);
  }

  async releaseSavepoint(name: string): Promise<void> {
    await this.conn.query(`RELEASE SAVEPOINT \`${name}\``);
  }

  async rollbackToSavepoint(name: string): Promise<void> {
    await this.conn.query(`ROLLBACK TO SAVEPOINT \`${name}\``);
  }
}

class NodeMysqlDriver implements SqlDriver {
  readonly dialect: SqlDialect = "mysql";
  readonly engine = "mysql2";

  constructor(private readonly pool: MysqlConn) {}

  async query(sql: string, params: readonly SqlValue[] = []): Promise<readonly SqlRow[]> {
    const bound = params.map((p) => normalizeSqlParam("mysql", p));
    const [rows] = await this.pool.query(sql, bound);
    return Array.isArray(rows) ? (rows as SqlRow[]).map((r) => ({ ...r })) : [];
  }

  async execute(sql: string, params: readonly SqlValue[] = []): Promise<SqlExecResult> {
    const bound = params.map((p) => normalizeSqlParam("mysql", p));
    const [res] = await this.pool.query(sql, bound);
    const hdr = res as { affectedRows?: number; insertId?: number };
    return {
      affectedRows: hdr.affectedRows ?? 0,
      lastInsertRowid: hdr.insertId,
    };
  }

  async beginTransaction(): Promise<SqlTransaction> {
    const conn = await this.pool.getConnection!();
    try {
      await conn.query("START TRANSACTION");
      return new NodeMysqlTx(conn);
    } catch (err) {
      conn.release?.();
      throw err;
    }
  }

  async close(): Promise<void> {
    await this.pool.end?.();
  }
}

/** Opens a MySQL/MariaDB pool using `mysql2/promise`. */
export async function openMysqlDriver(url: string, maxConnections?: number): Promise<SqlDriver> {
  const modName = "mysql2/promise";
  const mod = (await import(modName)) as {
    createPool: (opts: { uri: string; connectionLimit: number; timezone: string }) => MysqlConn;
  };
  const connectionLimit = resolvePoolMax(maxConnections);
  // DATETIME columns hold UTC: see normalizeSqlParam.
  return new NodeMysqlDriver(mod.createPool({ uri: url, connectionLimit, timezone: "Z" }));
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
