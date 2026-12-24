export type SqlDialectLike = "sqlite" | "postgres" | "mysql";
export type SqlValueLike = string | number | bigint | boolean | Uint8Array | Date | null;
export type SqlRowLike = Record<string, unknown>;

/**
 * Structural SQL executor interface matching `@tarvajs/database`'s `Database` and `SqlExecutor`
 * without introducing a circular package dependency between `@tarvajs/testing` and `@tarvajs/database`.
 */
export interface SqlExecutorLike {
  readonly dialect: SqlDialectLike;
  query(sql: string, params?: readonly SqlValueLike[]): Promise<readonly SqlRowLike[]>;
  execute?(sql: string, params?: readonly SqlValueLike[]): Promise<unknown>;
}

export interface TransactionalDatabaseLike extends SqlExecutorLike {
  transaction<T>(fn: () => Promise<T>): Promise<T>;
}

function quoteIdent(dialect: SqlDialectLike, ident: string): string {
  return ident
    .split(".")
    .map((part) => {
      if (!part || part.includes("\0")) {
        throw new Error(`Invalid SQL identifier: "${ident}"`);
      }
      if (dialect === "mysql") {
        return `\`${part.replace(/`/g, "``")}\``;
      }
      return `"${part.replace(/"/g, '""')}"`;
    })
    .join(".");
}

function buildWhereClause(
  dialect: SqlDialectLike,
  where: Record<string, SqlValueLike>,
): { clauses: string[]; params: SqlValueLike[] } {
  const clauses: string[] = [];
  const params: SqlValueLike[] = [];
  for (const [col, val] of Object.entries(where)) {
    const qCol = quoteIdent(dialect, col);
    if (val === null) {
      clauses.push(`${qCol} IS NULL`);
    } else {
      clauses.push(`${qCol} = ?`);
      params.push(val);
    }
  }
  return { clauses, params };
}

async function countWhere(
  db: SqlExecutorLike,
  table: string,
  clauses: readonly string[],
  params: readonly SqlValueLike[],
): Promise<number> {
  let sql = `SELECT COUNT(*) AS agg FROM ${quoteIdent(db.dialect, table)}`;
  if (clauses.length > 0) {
    sql += ` WHERE ${clauses.join(" AND ")}`;
  }
  const rows = await db.query(sql, params);
  return Number(rows[0]?.["agg"] ?? 0);
}

export async function assertDatabaseHas(
  db: SqlExecutorLike,
  table: string,
  where: Record<string, SqlValueLike>,
): Promise<void> {
  const { clauses, params } = buildWhereClause(db.dialect, where);
  const count = await countWhere(db, table, clauses, params);
  if (count === 0) {
    throw new Error(
      `Failed asserting that a row in table '${table}' matches ${JSON.stringify(where)}.`,
    );
  }
}

export async function assertDatabaseMissing(
  db: SqlExecutorLike,
  table: string,
  where: Record<string, SqlValueLike>,
): Promise<void> {
  const { clauses, params } = buildWhereClause(db.dialect, where);
  const count = await countWhere(db, table, clauses, params);
  if (count > 0) {
    throw new Error(
      `Failed asserting that table '${table}' does not contain a row matching ${JSON.stringify(where)} (found ${count}).`,
    );
  }
}

export async function assertDatabaseCount(
  db: SqlExecutorLike,
  table: string,
  count: number,
): Promise<void> {
  const actual = await countWhere(db, table, [], []);
  if (actual !== count) {
    throw new Error(
      `Failed asserting that table '${table}' has ${count} row(s); found ${actual}.`,
    );
  }
}

export async function assertDatabaseEmpty(db: SqlExecutorLike, table: string): Promise<void> {
  await assertDatabaseCount(db, table, 0);
}

export async function assertSoftDeleted(
  db: SqlExecutorLike,
  table: string,
  where: Record<string, SqlValueLike>,
  deletedAtColumn = "deleted_at",
): Promise<void> {
  const { clauses, params } = buildWhereClause(db.dialect, where);
  clauses.push(`${quoteIdent(db.dialect, deletedAtColumn)} IS NOT NULL`);
  const count = await countWhere(db, table, clauses, params);
  if (count === 0) {
    throw new Error(
      `Failed asserting that a row in table '${table}' matching ${JSON.stringify(where)} is soft-deleted (${deletedAtColumn} IS NOT NULL).`,
    );
  }
}

export async function assertNotSoftDeleted(
  db: SqlExecutorLike,
  table: string,
  where: Record<string, SqlValueLike>,
  deletedAtColumn = "deleted_at",
): Promise<void> {
  const { clauses, params } = buildWhereClause(db.dialect, where);
  clauses.push(`${quoteIdent(db.dialect, deletedAtColumn)} IS NULL`);
  const count = await countWhere(db, table, clauses, params);
  if (count === 0) {
    throw new Error(
      `Failed asserting that a row in table '${table}' matching ${JSON.stringify(where)} is not soft-deleted (${deletedAtColumn} IS NULL).`,
    );
  }
}

class RollbackSentinel {
  constructor(readonly value: unknown) {}
}

/**
 * Runs `fn` inside a database transaction (or nested savepoint if already inside one)
 * and always rolls back upon completion so tests leave the database untouched.
 */
export async function databaseTransactions<T>(
  db: TransactionalDatabaseLike,
  fn: () => Promise<T>,
): Promise<T> {
  try {
    await db.transaction(async () => {
      const result = await fn();
      throw new RollbackSentinel(result);
    });
  } catch (err) {
    if (err instanceof RollbackSentinel) {
      return err.value as T;
    }
    throw err;
  }
  throw new Error("databaseTransactions: transaction unexpectedly committed instead of rolling back.");
}

/**
 * Bound facade for database test assertions (also exposes static methods).
 */
export class DatabaseAssertions {
  constructor(private readonly db: SqlExecutorLike) {}

  static has = assertDatabaseHas;
  static missing = assertDatabaseMissing;
  static count = assertDatabaseCount;
  static empty = assertDatabaseEmpty;
  static softDeleted = assertSoftDeleted;
  static notSoftDeleted = assertNotSoftDeleted;

  has(table: string, where: Record<string, SqlValueLike>): Promise<void> {
    return assertDatabaseHas(this.db, table, where);
  }

  missing(table: string, where: Record<string, SqlValueLike>): Promise<void> {
    return assertDatabaseMissing(this.db, table, where);
  }

  count(table: string, count: number): Promise<void> {
    return assertDatabaseCount(this.db, table, count);
  }

  empty(table: string): Promise<void> {
    return assertDatabaseEmpty(this.db, table);
  }

  softDeleted(
    table: string,
    where: Record<string, SqlValueLike>,
    deletedAtColumn = "deleted_at",
  ): Promise<void> {
    return assertSoftDeleted(this.db, table, where, deletedAtColumn);
  }

  notSoftDeleted(
    table: string,
    where: Record<string, SqlValueLike>,
    deletedAtColumn = "deleted_at",
  ): Promise<void> {
    return assertNotSoftDeleted(this.db, table, where, deletedAtColumn);
  }
}

/**
 * Wraps individual test bodies in automatically rolled-back database transactions/savepoints.
 */
export class DatabaseTransactions {
  constructor(private readonly db: TransactionalDatabaseLike) {}

  run<T>(fn: () => Promise<T>): Promise<T> {
    return databaseTransactions(this.db, fn);
  }
}

export interface RefreshDatabaseOptions {
  readonly db: TransactionalDatabaseLike;
  readonly migrate?: () => Promise<void>;
  readonly seed?: () => Promise<void>;
}

/**
 * Laravel-style `RefreshDatabase` test harness: runs migrations (and optional seeders) once,
 * then isolates every test body inside a rolled-back transaction/savepoint.
 */
export class RefreshDatabase {
  private prepared = false;

  constructor(private readonly options: RefreshDatabaseOptions) {}

  async prepare(): Promise<void> {
    if (this.prepared) return;
    if (this.options.migrate) await this.options.migrate();
    if (this.options.seed) await this.options.seed();
    this.prepared = true;
  }

  async refresh(): Promise<void> {
    this.prepared = false;
    await this.prepare();
  }

  async run<T>(fn: () => Promise<T>): Promise<T> {
    await this.prepare();
    return databaseTransactions(this.options.db, fn);
  }
}
