import { HttpException } from "@tarva/core";
import type { Database } from "./database.js";
import { quoteIdent, type SqlExecResult, type SqlRow, type SqlValue } from "./driver.js";

export type ComparisonOp = "=" | "!=" | "<>" | "<" | "<=" | ">" | ">=" | "LIKE" | "NOT LIKE";
export type SortDirection = "asc" | "desc";

interface WhereClause {
  readonly boolean: "AND" | "OR";
  readonly sql: string;
  readonly params: readonly SqlValue[];
}

interface JoinClause {
  readonly type: "INNER" | "LEFT" | "RIGHT";
  readonly table: string;
  readonly first: string;
  readonly op: string;
  readonly second: string;
}

interface OrderClause {
  readonly column: string;
  readonly direction: SortDirection;
}

export interface OffsetPage<T> {
  readonly data: readonly T[];
  readonly total: number;
  readonly page: number;
  readonly perPage: number;
  readonly lastPage: number;
  readonly from: number;
  readonly to: number;
}

export interface CursorPage<T> {
  readonly data: readonly T[];
  readonly perPage: number;
  readonly nextCursor: string | null;
  readonly hasMore: boolean;
}

export interface SimplePage<T> {
  readonly data: readonly T[];
  readonly page: number;
  readonly perPage: number;
  readonly hasMore: boolean;
  readonly from: number;
  readonly to: number;
}

const ALLOWED_OPS = new Set<string>(["=", "!=", "<>", "<", "<=", ">", ">=", "LIKE", "NOT LIKE"]);

/**
 * SARGable fluent SQL query builder.
 *
 * Intentionally omits non-SARGable helpers (`whereDate`, `whereYear`, `whereMonth`)
 * that wrap indexed columns in SQL functions. Use explicit range predicates instead:
 * `where("created_at", ">=", start).where("created_at", "<", end)`.
 */
export class QueryBuilder<T extends SqlRow = SqlRow> {
  private readonly db: Database;
  private readonly tableName: string;
  private columns: string[] = [];
  private isDistinct = false;
  private readonly wheres: WhereClause[] = [];
  private readonly joins: JoinClause[] = [];
  private readonly orders: OrderClause[] = [];
  private readonly groups: string[] = [];
  private readonly havings: WhereClause[] = [];
  private readonly unions: Array<{ readonly all: boolean; readonly query: QueryBuilder<SqlRow> }> = [];
  private limitValue: number | undefined;
  private offsetValue: number | undefined;
  private lockMode: "none" | "update" | "update_skip_locked" = "none";

  constructor(db: Database, tableName: string) {
    this.db = db;
    this.tableName = tableName;
  }

  private q(ident: string): string {
    return quoteIdent(this.db.dialect, ident);
  }

  clone(): QueryBuilder<T> {
    const copy = new QueryBuilder<T>(this.db, this.tableName);
    copy.columns = [...this.columns];
    copy.isDistinct = this.isDistinct;
    copy.wheres.push(...this.wheres);
    copy.joins.push(...this.joins);
    copy.orders.push(...this.orders);
    copy.groups.push(...this.groups);
    copy.havings.push(...this.havings);
    copy.unions.push(...this.unions);
    copy.limitValue = this.limitValue;
    copy.offsetValue = this.offsetValue;
    copy.lockMode = this.lockMode;
    return copy;
  }

  select(...cols: string[]): this {
    this.columns = [...cols];
    return this;
  }

  distinct(): this {
    this.isDistinct = true;
    return this;
  }

  where(cb: (q: QueryBuilder<T>) => void): this;
  where(column: string, valueOrOp: SqlValue | ComparisonOp, maybeValue?: SqlValue): this;
  where(
    columnOrCb: string | ((q: QueryBuilder<T>) => void),
    valueOrOp?: SqlValue | ComparisonOp,
    maybeValue?: SqlValue,
  ): this {
    if (typeof columnOrCb === "function") {
      return this.addWhereGroup("AND", columnOrCb);
    }
    return this.addWhere("AND", columnOrCb, valueOrOp as SqlValue | ComparisonOp, maybeValue);
  }

  orWhere(cb: (q: QueryBuilder<T>) => void): this;
  orWhere(column: string, valueOrOp: SqlValue | ComparisonOp, maybeValue?: SqlValue): this;
  orWhere(
    columnOrCb: string | ((q: QueryBuilder<T>) => void),
    valueOrOp?: SqlValue | ComparisonOp,
    maybeValue?: SqlValue,
  ): this {
    if (typeof columnOrCb === "function") {
      return this.addWhereGroup("OR", columnOrCb);
    }
    return this.addWhere("OR", columnOrCb, valueOrOp as SqlValue | ComparisonOp, maybeValue);
  }

  private addWhereGroup(bool: "AND" | "OR", cb: (q: QueryBuilder<T>) => void): this {
    const nested = new QueryBuilder<T>(this.db, this.tableName);
    cb(nested);
    const compiled = nested.compileWhere(nested.wheres);
    if (compiled.sql) {
      this.wheres.push({
        boolean: bool,
        sql: `(${compiled.sql})`,
        params: compiled.params,
      });
    }
    return this;
  }

  private addWhere(
    bool: "AND" | "OR",
    column: string,
    valueOrOp: SqlValue | ComparisonOp,
    maybeValue?: SqlValue,
  ): this {
    let op: string;
    let val: SqlValue;
    if (maybeValue !== undefined) {
      op = String(valueOrOp).toUpperCase();
      if (!ALLOWED_OPS.has(op)) {
        throw new Error(`Unsupported SQL comparison operator: "${op}"`);
      }
      val = maybeValue;
    } else {
      op = "=";
      val = valueOrOp as SqlValue;
    }
    if (val === null && (op === "=" || op === "!=" || op === "<>")) {
      this.wheres.push({
        boolean: bool,
        sql: `${this.q(column)} ${op === "=" ? "IS NULL" : "IS NOT NULL"}`,
        params: [],
      });
    } else {
      this.wheres.push({
        boolean: bool,
        sql: `${this.q(column)} ${op} ?`,
        params: [val],
      });
    }
    return this;
  }

  whereIn(column: string, values: readonly SqlValue[]): this {
    return this.addWhereIn("AND", column, values);
  }

  orWhereIn(column: string, values: readonly SqlValue[]): this {
    return this.addWhereIn("OR", column, values);
  }

  private addWhereIn(bool: "AND" | "OR", column: string, values: readonly SqlValue[]): this {
    if (values.length === 0) {
      this.wheres.push({ boolean: bool, sql: "1 = 0", params: [] });
      return this;
    }
    const placeholders = values.map(() => "?").join(", ");
    this.wheres.push({
      boolean: bool,
      sql: `${this.q(column)} IN (${placeholders})`,
      params: values,
    });
    return this;
  }

  whereNotIn(column: string, values: readonly SqlValue[]): this {
    if (values.length === 0) return this;
    const placeholders = values.map(() => "?").join(", ");
    this.wheres.push({
      boolean: "AND",
      sql: `${this.q(column)} NOT IN (${placeholders})`,
      params: values,
    });
    return this;
  }

  whereNull(column: string): this {
    this.wheres.push({ boolean: "AND", sql: `${this.q(column)} IS NULL`, params: [] });
    return this;
  }

  orWhereNull(column: string): this {
    this.wheres.push({ boolean: "OR", sql: `${this.q(column)} IS NULL`, params: [] });
    return this;
  }

  whereNotNull(column: string): this {
    this.wheres.push({ boolean: "AND", sql: `${this.q(column)} IS NOT NULL`, params: [] });
    return this;
  }

  orWhereNotNull(column: string): this {
    this.wheres.push({ boolean: "OR", sql: `${this.q(column)} IS NOT NULL`, params: [] });
    return this;
  }

  whereBetween(column: string, start: SqlValue, end: SqlValue): this {
    this.wheres.push({
      boolean: "AND",
      sql: `${this.q(column)} BETWEEN ? AND ?`,
      params: [start, end],
    });
    return this;
  }

  whereNotBetween(column: string, start: SqlValue, end: SqlValue): this {
    this.wheres.push({
      boolean: "AND",
      sql: `${this.q(column)} NOT BETWEEN ? AND ?`,
      params: [start, end],
    });
    return this;
  }

  whereColumn(first: string, opOrSecond: ComparisonOp | string, maybeSecond?: string): this {
    let op: string;
    let second: string;
    if (maybeSecond !== undefined) {
      op = String(opOrSecond).toUpperCase();
      if (!ALLOWED_OPS.has(op)) {
        throw new Error(`Unsupported SQL comparison operator: "${op}"`);
      }
      second = maybeSecond;
    } else {
      op = "=";
      second = opOrSecond;
    }
    this.wheres.push({
      boolean: "AND",
      sql: `${this.q(first)} ${op} ${this.q(second)}`,
      params: [],
    });
    return this;
  }

  whereExists(sub: QueryBuilder<SqlRow>): this {
    const compiled = sub.toSelectSql();
    this.wheres.push({
      boolean: "AND",
      sql: `EXISTS (${compiled.sql})`,
      params: compiled.params,
    });
    return this;
  }

  whereNotExists(sub: QueryBuilder<SqlRow>): this {
    const compiled = sub.toSelectSql();
    this.wheres.push({
      boolean: "AND",
      sql: `NOT EXISTS (${compiled.sql})`,
      params: compiled.params,
    });
    return this;
  }

  union(other: QueryBuilder<SqlRow>): this {
    this.unions.push({ all: false, query: other.clone() });
    return this;
  }

  unionAll(other: QueryBuilder<SqlRow>): this {
    this.unions.push({ all: true, query: other.clone() });
    return this;
  }

  whereLike(column: string, pattern: string): this {
    return this.where(column, "LIKE", pattern);
  }

  whereRaw(sql: string, params: readonly SqlValue[] = []): this {
    this.wheres.push({ boolean: "AND", sql: `(${sql})`, params });
    return this;
  }

  join(table: string, first: string, op: string, second: string): this {
    this.joins.push({ type: "INNER", table, first, op, second });
    return this;
  }

  leftJoin(table: string, first: string, op: string, second: string): this {
    this.joins.push({ type: "LEFT", table, first, op, second });
    return this;
  }

  groupBy(...cols: string[]): this {
    this.groups.push(...cols);
    return this;
  }

  having(sql: string, params: readonly SqlValue[] = []): this {
    this.havings.push({ boolean: "AND", sql, params });
    return this;
  }

  orderBy(column: string, direction: SortDirection = "asc"): this {
    this.orders.push({ column, direction });
    return this;
  }

  limit(n: number): this {
    this.limitValue = n;
    return this;
  }

  offset(n: number): this {
    this.offsetValue = n;
    return this;
  }

  lockForUpdate(): this {
    this.lockMode = "update";
    return this;
  }

  lockForUpdateSkipLocked(): this {
    this.lockMode = "update_skip_locked";
    return this;
  }

  private compileWhere(clauses: readonly WhereClause[]): { sql: string; params: SqlValue[] } {
    if (clauses.length === 0) return { sql: "", params: [] };
    const parts: string[] = [];
    const params: SqlValue[] = [];
    for (let i = 0; i < clauses.length; i++) {
      const c = clauses[i]!;
      parts.push(i === 0 ? c.sql : `${c.boolean} ${c.sql}`);
      params.push(...c.params);
    }
    return { sql: parts.join(" "), params };
  }

  toSelectSql(): { sql: string; params: SqlValue[] } {
    const selectList =
      this.columns.length === 0 ? "*" : this.columns.map((c) => this.q(c)).join(", ");
    let sql = `SELECT ${this.isDistinct ? "DISTINCT " : ""}${selectList} FROM ${this.q(this.tableName)}`;
    const params: SqlValue[] = [];

    for (const j of this.joins) {
      sql += ` ${j.type} JOIN ${this.q(j.table)} ON ${this.q(j.first)} ${j.op} ${this.q(j.second)}`;
    }

    const w = this.compileWhere(this.wheres);
    if (w.sql) {
      sql += ` WHERE ${w.sql}`;
      params.push(...w.params);
    }

    if (this.groups.length > 0) {
      sql += ` GROUP BY ${this.groups.map((g) => this.q(g)).join(", ")}`;
    }

    const h = this.compileWhere(this.havings);
    if (h.sql) {
      sql += ` HAVING ${h.sql}`;
      params.push(...h.params);
    }

    for (const u of this.unions) {
      const compiled = u.query.toSelectSql();
      sql += `${u.all ? " UNION ALL " : " UNION "}${compiled.sql}`;
      params.push(...compiled.params);
    }

    if (this.orders.length > 0) {
      sql += ` ORDER BY ${this.orders
        .map((o) => `${this.q(o.column)} ${o.direction.toUpperCase()}`)
        .join(", ")}`;
    }

    if (this.limitValue !== undefined) {
      sql += ` LIMIT ${Math.max(0, Math.floor(this.limitValue))}`;
    }
    if (this.offsetValue !== undefined) {
      sql += ` OFFSET ${Math.max(0, Math.floor(this.offsetValue))}`;
    }
    if (this.lockMode === "update" && this.db.dialect !== "sqlite") {
      sql += " FOR UPDATE";
    } else if (this.lockMode === "update_skip_locked" && this.db.dialect !== "sqlite") {
      sql += " FOR UPDATE SKIP LOCKED";
    }
    return { sql, params };
  }

  async get(): Promise<readonly T[]> {
    const { sql, params } = this.toSelectSql();
    const rows =
      this.lockMode !== "none"
        ? await this.db.queryPrimary(sql, params)
        : await this.db.query(sql, params);
    return rows as readonly T[];
  }

  async first(): Promise<T | undefined> {
    const rows = await this.clone().limit(1).get();
    return rows[0];
  }

  async firstOrFail(message = "Resource not found."): Promise<T> {
    const row = await this.first();
    if (!row) throw HttpException.notFound(message);
    return row;
  }

  async exists(): Promise<boolean> {
    return (await this.count()) > 0;
  }

  async count(column = "*"): Promise<number> {
    const copy = this.clone();
    copy.columns = [];
    copy.orders.length = 0;
    copy.limitValue = undefined;
    copy.offsetValue = undefined;
    const w = copy.compileWhere(copy.wheres);
    let sql = `SELECT COUNT(${column === "*" ? "*" : this.q(column)}) AS agg FROM ${this.q(this.tableName)}`;
    for (const j of copy.joins) {
      sql += ` ${j.type} JOIN ${this.q(j.table)} ON ${this.q(j.first)} ${j.op} ${this.q(j.second)}`;
    }
    if (w.sql) sql += ` WHERE ${w.sql}`;
    const rows = await this.db.query(sql, w.params);
    return Number(rows[0]?.["agg"] ?? 0);
  }

  private async aggregate(fn: "SUM" | "AVG" | "MIN" | "MAX", column: string): Promise<number | null> {
    const w = this.compileWhere(this.wheres);
    let sql = `SELECT ${fn}(${this.q(column)}) AS agg FROM ${this.q(this.tableName)}`;
    if (w.sql) sql += ` WHERE ${w.sql}`;
    const rows = await this.db.query(sql, w.params);
    const val = rows[0]?.["agg"];
    return val === null || val === undefined ? null : Number(val);
  }

  sum(column: string): Promise<number | null> {
    return this.aggregate("SUM", column);
  }

  avg(column: string): Promise<number | null> {
    return this.aggregate("AVG", column);
  }

  min(column: string): Promise<number | null> {
    return this.aggregate("MIN", column);
  }

  max(column: string): Promise<number | null> {
    return this.aggregate("MAX", column);
  }

  async pluck<K extends keyof T>(column: K): Promise<readonly T[K][]> {
    const rows = await this.clone().select(String(column)).get();
    return rows.map((r) => r[column]);
  }

  async paginate(page = 1, perPage = 15): Promise<OffsetPage<T>> {
    const safePage = Math.max(1, Math.floor(page));
    const safePerPage = Math.max(1, Math.min(500, Math.floor(perPage)));
    const total = await this.count();
    const lastPage = Math.max(1, Math.ceil(total / safePerPage));
    const offset = (safePage - 1) * safePerPage;
    const data = await this.clone().limit(safePerPage).offset(offset).get();
    return {
      data,
      total,
      page: safePage,
      perPage: safePerPage,
      lastPage,
      from: data.length === 0 ? 0 : offset + 1,
      to: offset + data.length,
    };
  }

  /** Keyset cursor pagination on a monotonically ordered column (default `id`). */
  async cursorPaginate(
    perPage = 15,
    cursor?: string | null,
    column = "id",
    direction: SortDirection = "asc",
  ): Promise<CursorPage<T>> {
    const safePerPage = Math.max(1, Math.min(500, Math.floor(perPage)));
    const q = this.clone();
    if (cursor) {
      const decoded = decodeCursor(cursor);
      q.where(column, direction === "asc" ? ">" : "<", decoded);
    }
    q.orderBy(column, direction).limit(safePerPage + 1);
    const rows = await q.get();
    const hasMore = rows.length > safePerPage;
    const data = hasMore ? rows.slice(0, safePerPage) : rows;
    const last = data[data.length - 1];
    const nextCursor =
      hasMore && last !== undefined ? encodeCursor(last[column] as SqlValue) : null;
    return { data, perPage: safePerPage, nextCursor, hasMore };
  }

  /** Offset pagination without executing a `COUNT(*)` query (fetches `perPage + 1` rows). */
  async simplePaginate(perPage = 15, page = 1): Promise<SimplePage<T>> {
    const safePerPage = Math.max(1, Math.min(500, Math.floor(perPage)));
    const safePage = Math.max(1, Math.floor(page));
    const offset = (safePage - 1) * safePerPage;
    const rows = await this.clone().limit(safePerPage + 1).offset(offset).get();
    const hasMore = rows.length > safePerPage;
    const data = hasMore ? rows.slice(0, safePerPage) : rows;
    return {
      data,
      page: safePage,
      perPage: safePerPage,
      hasMore,
      from: data.length === 0 ? 0 : offset + 1,
      to: offset + data.length,
    };
  }

  /**
   * Keyset-based chunking by monotonically ordered column (default `"id"`).
   * Safe against row deletions/updates during iteration; return `false` from `cb` to stop early.
   */
  async chunkById(
    size: number,
    cb: (rows: readonly T[], page: number) => void | boolean | Promise<void | boolean>,
    column = "id",
  ): Promise<boolean> {
    const safeSize = Math.max(1, Math.floor(size));
    let lastId: SqlValue | undefined;
    let page = 1;
    while (true) {
      const q = this.clone();
      if (lastId !== undefined) {
        q.where(column, ">", lastId);
      }
      q.orderBy(column, "asc").limit(safeSize);
      const rows = await q.get();
      if (rows.length === 0) {
        return true;
      }
      const res = await cb(rows, page++);
      if (res === false) {
        return false;
      }
      if (rows.length < safeSize) {
        return true;
      }
      lastId = rows[rows.length - 1]![column] as SqlValue;
    }
  }

  async increment(
    column: string,
    amount = 1,
    extra: Record<string, SqlValue> = {},
  ): Promise<number> {
    return this.adjustNumericColumn(column, "+", amount, extra);
  }

  async decrement(
    column: string,
    amount = 1,
    extra: Record<string, SqlValue> = {},
  ): Promise<number> {
    return this.adjustNumericColumn(column, "-", amount, extra);
  }

  private async adjustNumericColumn(
    column: string,
    op: "+" | "-",
    amount: number,
    extra: Record<string, SqlValue>,
  ): Promise<number> {
    const colQuoted = this.q(column);
    const setParts: string[] = [`${colQuoted} = ${colQuoted} ${op} ?`];
    const params: SqlValue[] = [amount];
    for (const [k, v] of Object.entries(extra)) {
      setParts.push(`${this.q(k)} = ?`);
      params.push(v);
    }
    let sql = `UPDATE ${this.q(this.tableName)} SET ${setParts.join(", ")}`;
    const w = this.compileWhere(this.wheres);
    if (w.sql) {
      sql += ` WHERE ${w.sql}`;
      params.push(...w.params);
    }
    const res = await this.db.execute(sql, params);
    return res.affectedRows;
  }

  async insert(values: Record<string, SqlValue>): Promise<SqlExecResult> {
    const keys = Object.keys(values);
    if (keys.length === 0) throw new Error("Cannot insert an empty row.");
    const cols = keys.map((k) => this.q(k)).join(", ");
    const placeholders = keys.map(() => "?").join(", ");
    const params = keys.map((k) => values[k]!);
    const sql = `INSERT INTO ${this.q(this.tableName)} (${cols}) VALUES (${placeholders})`;
    return this.db.execute(sql, params);
  }

  async insertGetId(values: Record<string, SqlValue>, idColumn = "id"): Promise<number | string> {
    const keys = Object.keys(values);
    if (keys.length === 0) throw new Error("Cannot insert an empty row.");
    const cols = keys.map((k) => this.q(k)).join(", ");
    const placeholders = keys.map(() => "?").join(", ");
    const params = keys.map((k) => values[k]!);
    if (this.db.dialect === "postgres") {
      const sql = `INSERT INTO ${this.q(this.tableName)} (${cols}) VALUES (${placeholders}) RETURNING ${this.q(idColumn)}`;
      const rows = await this.db.queryPrimary(sql, params);
      const id = rows[0]?.[idColumn];
      if (id === undefined || id === null) {
        throw new Error(`INSERT RETURNING ${idColumn} did not yield an id.`);
      }
      return typeof id === "bigint" ? Number(id) : (id as number | string);
    }
    const res = await this.insert(values);
    if (res.lastInsertRowid !== undefined) {
      return typeof res.lastInsertRowid === "bigint"
        ? Number(res.lastInsertRowid)
        : res.lastInsertRowid;
    }
    if (values[idColumn] !== undefined && values[idColumn] !== null) {
      return values[idColumn] as number | string;
    }
    throw new Error(`Insert into "${this.tableName}" did not return an auto-generated id.`);
  }

  async update(values: Record<string, SqlValue>): Promise<number> {
    const keys = Object.keys(values);
    if (keys.length === 0) return 0;
    const setSql = keys.map((k) => `${this.q(k)} = ?`).join(", ");
    const params: SqlValue[] = keys.map((k) => values[k]!);
    let sql = `UPDATE ${this.q(this.tableName)} SET ${setSql}`;
    const w = this.compileWhere(this.wheres);
    if (w.sql) {
      sql += ` WHERE ${w.sql}`;
      params.push(...w.params);
    }
    const res = await this.db.execute(sql, params);
    return res.affectedRows;
  }

  async delete(): Promise<number> {
    let sql = `DELETE FROM ${this.q(this.tableName)}`;
    const w = this.compileWhere(this.wheres);
    if (w.sql) {
      sql += ` WHERE ${w.sql}`;
    }
    const res = await this.db.execute(sql, w.params);
    return res.affectedRows;
  }

  async upsert(
    values: Record<string, SqlValue>,
    uniqueBy: readonly string[],
    updateColumns?: readonly string[],
  ): Promise<SqlExecResult> {
    const keys = Object.keys(values);
    if (keys.length === 0) throw new Error("Cannot upsert an empty row.");
    const cols = keys.map((k) => this.q(k)).join(", ");
    const placeholders = keys.map(() => "?").join(", ");
    const params = keys.map((k) => values[k]!);
    const toUpdate = updateColumns ?? keys.filter((k) => !uniqueBy.includes(k));

    if (this.db.dialect === "mysql") {
      const updates = toUpdate.map((k) => `${this.q(k)} = VALUES(${this.q(k)})`).join(", ");
      const sql = `INSERT INTO ${this.q(this.tableName)} (${cols}) VALUES (${placeholders}) ON DUPLICATE KEY UPDATE ${updates}`;
      return this.db.execute(sql, params);
    }
    const conflictTarget = uniqueBy.map((k) => this.q(k)).join(", ");
    const action =
      toUpdate.length === 0
        ? "DO NOTHING"
        : `DO UPDATE SET ${toUpdate.map((k) => `${this.q(k)} = excluded.${this.q(k)}`).join(", ")}`;
    const sql = `INSERT INTO ${this.q(this.tableName)} (${cols}) VALUES (${placeholders}) ON CONFLICT (${conflictTarget}) ${action}`;
    return this.db.execute(sql, params);
  }
}

function encodeCursor(value: SqlValue): string {
  return Buffer.from(JSON.stringify({ v: value }), "utf8").toString("base64url");
}

function decodeCursor(cursor: string): SqlValue {
  try {
    const parsed = JSON.parse(Buffer.from(cursor, "base64url").toString("utf8")) as {
      v: SqlValue;
    };
    return parsed.v;
  } catch {
    throw HttpException.badRequest("Invalid pagination cursor.");
  }
}
