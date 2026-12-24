import { HttpException } from "@tarvajs/core";
import { isTransientTransactionError, type Database } from "./database.js";
import { quoteIdent, type SqlExecResult, type SqlRow, type SqlValue } from "./driver.js";

export type ComparisonOp = "=" | "!=" | "<>" | "<" | "<=" | ">" | ">=" | "LIKE" | "NOT LIKE";
export type SortDirection = "asc" | "desc";
export type VectorMetric = "cosine" | "l2" | "inner_product";

export interface FullTextOptions {
  /** PostgreSQL text search configuration language (default `"english"`). */
  readonly language?: string;
  /** MySQL FULLTEXT search mode (default `"natural"`). */
  readonly mode?: "natural" | "boolean";
}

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

interface RawSelectClause {
  readonly sql: string;
  readonly params: readonly SqlValue[];
}

/** Where a page ended: the value of its order column. */
interface PagePosition {
  readonly value: SqlValue;
  /** `value` is the database's own text of a time, which a `Date` would round to milliseconds. */
  readonly exact: boolean;
}

/** The hidden column with that text. */
const POSITION_COLUMN = "tarva_page_position";
const TIME_TEXT = /^\d{4,}-\d\d-\d\d \d\d:\d\d:\d\d(?:\.\d+)?([+-]\d\d(?::\d\d){0,2})?$/;

type OrderClause =
  | { readonly kind: "column"; readonly column: string; readonly direction: SortDirection }
  | { readonly kind: "raw"; readonly sql: string; readonly params: readonly SqlValue[] };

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
const NUMERIC_COMPARE_OPS = new Set<string>(["=", "!=", "<>", "<", "<=", ">", ">="]);

function vectorOperator(metric: VectorMetric): string {
  if (metric === "cosine") return "<=>";
  if (metric === "l2") return "<->";
  if (metric === "inner_product") return "<#>";
  throw new Error(`Unsupported vector distance metric: "${String(metric)}"`);
}

function formatVectorLiteral(vector: readonly number[] | Float32Array): string {
  const len = vector.length;
  if (len === 0) {
    throw new Error("Vector embedding must not be empty.");
  }
  const parts: string[] = new Array(len);
  for (let i = 0; i < len; i++) {
    const n = vector[i]!;
    if (!Number.isFinite(n)) {
      throw new Error(`Vector embedding contains non-finite value at index ${i}.`);
    }
    parts[i] = String(n);
  }
  return `[${parts.join(",")}]`;
}

function buildSqliteJsonContains(
  col: string,
  value: unknown,
): { sql: string; params: SqlValue[] } {
  if (value === null) {
    return {
      sql: `EXISTS (SELECT 1 FROM json_each(${col}) WHERE json_each.type = 'null')`,
      params: [],
    };
  }
  if (typeof value === "string" || typeof value === "number") {
    return {
      sql: `EXISTS (SELECT 1 FROM json_each(${col}) WHERE json_each.value = ?)`,
      params: [value],
    };
  }
  if (typeof value === "boolean") {
    return {
      sql: `EXISTS (SELECT 1 FROM json_each(${col}) WHERE json_each.type = ?)`,
      params: [value ? "true" : "false"],
    };
  }
  if (Array.isArray(value)) {
    if (value.length === 0) {
      return { sql: `json_valid(${col}) = 1`, params: [] };
    }
    const parts: string[] = [];
    const params: SqlValue[] = [];
    for (const el of value) {
      if (el !== null && typeof el === "object") {
        parts.push(`EXISTS (SELECT 1 FROM json_each(${col}) WHERE json(json_each.value) = json(?))`);
        params.push(JSON.stringify(el));
      } else {
        const sub = buildSqliteJsonContains(col, el);
        parts.push(sub.sql);
        params.push(...sub.params);
      }
    }
    return { sql: parts.length === 1 ? parts[0]! : `(${parts.join(" AND ")})`, params };
  }
  if (typeof value === "object") {
    const entries = Object.entries(value as Record<string, unknown>);
    if (entries.length === 0) {
      return { sql: `json_type(${col}) = 'object'`, params: [] };
    }
    const keyParts: string[] = [];
    const keyParams: SqlValue[] = [];
    for (const [k, v] of entries) {
      const path = `$."${k.replace(/\\/g, "\\\\").replace(/"/g, '\\"')}"`;
      if (v === null) {
        keyParts.push(`json_type(${col}, ?) = 'null'`);
        keyParams.push(path);
      } else if (typeof v === "boolean") {
        keyParts.push(`json_type(${col}, ?) = ?`);
        keyParams.push(path, v ? "true" : "false");
      } else if (typeof v === "string" || typeof v === "number") {
        keyParts.push(`json_extract(${col}, ?) = ?`);
        keyParams.push(path, v);
      } else {
        keyParts.push(`json(json_extract(${col}, ?)) = json(?)`);
        keyParams.push(path, JSON.stringify(v));
      }
    }
    const keySql = keyParts.join(" AND ");
    return {
      sql: `(CASE WHEN json_type(${col}) = 'array' THEN EXISTS (SELECT 1 FROM json_each(${col}) WHERE json(json_each.value) = json(?)) ELSE (${keySql}) END)`,
      params: [JSON.stringify(value), ...keyParams],
    };
  }
  return {
    sql: `EXISTS (SELECT 1 FROM json_each(${col}) WHERE json_each.value = ?)`,
    params: [String(value)],
  };
}

/**
 * SARGable fluent SQL query builder.
 *
 * Intentionally omits non-SARGable helpers (`whereDate`, `whereYear`, `whereMonth`)
 * that wrap indexed columns in SQL functions. Use explicit range predicates instead:
 * `where("created_at", ">=", start).where("created_at", "<", end)`.
 */
export class QueryBuilder<T extends SqlRow = SqlRow> {
  protected readonly db: Database;
  protected readonly tableName: string;
  protected tableAlias: string | undefined;
  protected columns: string[] = [];
  protected readonly rawSelects: RawSelectClause[] = [];
  protected isDistinct = false;
  protected readonly wheres: WhereClause[] = [];
  protected readonly joins: JoinClause[] = [];
  protected readonly orders: OrderClause[] = [];
  protected readonly groups: string[] = [];
  protected readonly havings: WhereClause[] = [];
  protected readonly unions: Array<{ readonly all: boolean; readonly query: QueryBuilder<SqlRow> }> = [];
  protected fromSubquery: { readonly query: QueryBuilder<SqlRow>; readonly alias: string } | undefined;
  protected readonly stripInternalColumns: string[] = [];
  /** Set for a query that reads a page: `get` puts the position of each row in it. */
  private positions: { readonly column: string; readonly found: PagePosition[] } | undefined;
  protected limitValue: number | undefined;
  protected offsetValue: number | undefined;
  protected lockMode: "none" | "update" | "update_skip_locked" = "none";

  constructor(db: Database, tableName: string) {
    this.db = db;
    this.tableName = tableName;
  }

  protected q(ident: string): string {
    return quoteIdent(this.db.dialect, ident);
  }

  protected hasExplicitSelect(): boolean {
    return this.columns.length > 0 || this.rawSelects.length > 0;
  }

  protected copyStateTo(copy: QueryBuilder<T>): void {
    copy.tableAlias = this.tableAlias;
    copy.columns = [...this.columns];
    copy.rawSelects.push(...this.rawSelects);
    copy.isDistinct = this.isDistinct;
    copy.wheres.push(...this.wheres);
    copy.joins.push(...this.joins);
    copy.orders.push(...this.orders);
    copy.groups.push(...this.groups);
    copy.havings.push(...this.havings);
    copy.unions.push(...this.unions);
    copy.fromSubquery = this.fromSubquery
      ? { query: this.fromSubquery.query.clone(), alias: this.fromSubquery.alias }
      : undefined;
    copy.stripInternalColumns.push(...this.stripInternalColumns);
    copy.limitValue = this.limitValue;
    copy.offsetValue = this.offsetValue;
    copy.lockMode = this.lockMode;
  }

  clone(): QueryBuilder<T> {
    const copy = new QueryBuilder<T>(this.db, this.tableName);
    this.copyStateTo(copy);
    return copy;
  }

  select(...cols: string[]): this {
    this.columns = [...cols];
    return this;
  }

  selectRaw(sql: string, params: readonly SqlValue[] = []): this {
    this.rawSelects.push({ sql, params });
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

  /**
   * Filters rows where the JSON column contains `value`.
   * Dialect-aware: PostgreSQL `@>`, MySQL `JSON_CONTAINS`, SQLite `json_each` / `json_extract`.
   */
  whereJsonContains(column: string, value: unknown): this {
    return this.addWhereJsonContains("AND", column, value);
  }

  orWhereJsonContains(column: string, value: unknown): this {
    return this.addWhereJsonContains("OR", column, value);
  }

  private addWhereJsonContains(bool: "AND" | "OR", column: string, value: unknown): this {
    const col = this.q(column);
    if (this.db.dialect === "postgres") {
      this.wheres.push({
        boolean: bool,
        sql: `${col}::jsonb @> ?::jsonb`,
        params: [JSON.stringify(value)],
      });
    } else if (this.db.dialect === "mysql") {
      this.wheres.push({
        boolean: bool,
        sql: `JSON_CONTAINS(${col}, ?)`,
        params: [JSON.stringify(value)],
      });
    } else {
      const compiled = buildSqliteJsonContains(col, value);
      this.wheres.push({
        boolean: bool,
        sql: compiled.sql,
        params: compiled.params,
      });
    }
    return this;
  }

  /**
   * Filters rows by the length of a JSON array/object column.
   * Dialect-aware: SQLite `json_array_length`, PostgreSQL `jsonb_array_length`, MySQL `JSON_LENGTH`.
   */
  whereJsonLength(column: string, length: number): this;
  whereJsonLength(column: string, operator: ComparisonOp, length: number): this;
  whereJsonLength(
    column: string,
    operatorOrLength: ComparisonOp | number,
    maybeLength?: number,
  ): this {
    let op: string;
    let length: number;
    if (maybeLength !== undefined) {
      op = String(operatorOrLength).toUpperCase();
      if (!NUMERIC_COMPARE_OPS.has(op)) {
        throw new Error(`Unsupported JSON length comparison operator: "${op}"`);
      }
      length = maybeLength;
    } else {
      op = "=";
      length = operatorOrLength as number;
    }
    const col = this.q(column);
    const fn =
      this.db.dialect === "postgres"
        ? `jsonb_array_length(${col}::jsonb)`
        : this.db.dialect === "mysql"
          ? `JSON_LENGTH(${col})`
          : `json_array_length(${col})`;
    this.wheres.push({
      boolean: "AND",
      sql: `${fn} ${op} ?`,
      params: [length],
    });
    return this;
  }

  /**
   * Full-text search across one or more columns.
   * - PostgreSQL: `to_tsvector(...) @@ plainto_tsquery(...)`
   * - MySQL: `MATCH (...) AGAINST (? IN NATURAL LANGUAGE / BOOLEAN MODE)`
   * - SQLite: case-insensitive `LIKE` fallback across columns
   */
  whereFullText(
    columns: string | readonly string[],
    query: string,
    opts?: FullTextOptions,
  ): this {
    const cols = Array.isArray(columns) ? columns : [columns];
    if (cols.length === 0) {
      throw new Error("whereFullText requires at least one column.");
    }
    if (this.db.dialect === "postgres") {
      const lang = opts?.language ?? "english";
      if (!/^[a-zA-Z0-9_]+$/.test(lang)) {
        throw new Error(`Invalid PostgreSQL text search language: "${lang}"`);
      }
      const concat = cols.map((c) => `COALESCE(${this.q(c)}, '')`).join(" || ' ' || ");
      this.wheres.push({
        boolean: "AND",
        sql: `to_tsvector('${lang}', ${concat}) @@ plainto_tsquery('${lang}', ?)`,
        params: [query],
      });
    } else if (this.db.dialect === "mysql") {
      const modeSql =
        opts?.mode === "boolean" ? "IN BOOLEAN MODE" : "IN NATURAL LANGUAGE MODE";
      const colList = cols.map((c) => this.q(c)).join(", ");
      this.wheres.push({
        boolean: "AND",
        sql: `MATCH (${colList}) AGAINST (? ${modeSql})`,
        params: [query],
      });
    } else {
      const pattern = `%${query.toLowerCase()}%`;
      const parts = cols.map((c) => `LOWER(${this.q(c)}) LIKE ?`);
      this.wheres.push({
        boolean: "AND",
        sql: `(${parts.join(" OR ")})`,
        params: cols.map(() => pattern),
      });
    }
    return this;
  }

  /**
   * Selects a pgvector similarity distance expression as `alias` alongside selected columns.
   * Supported metrics: `"cosine"` (`<=>`), `"l2"` (`<->`), `"inner_product"` (`<#>`).
   */
  selectVectorDistance(
    column: string,
    vector: readonly number[] | Float32Array,
    metric: VectorMetric = "cosine",
    alias = "distance",
  ): this {
    const op = vectorOperator(metric);
    const literal = formatVectorLiteral(vector);
    return this.selectRaw(`${this.q(column)} ${op} ?::vector AS ${this.q(alias)}`, [literal]);
  }

  /**
   * Orders rows by pgvector similarity distance.
   * Supported metrics: `"cosine"` (`<=>`), `"l2"` (`<->`), `"inner_product"` (`<#>`).
   */
  orderByVectorDistance(
    column: string,
    vector: readonly number[] | Float32Array,
    metric: VectorMetric = "cosine",
    direction: SortDirection = "asc",
  ): this {
    const op = vectorOperator(metric);
    const literal = formatVectorLiteral(vector);
    return this.orderByRaw(`${this.q(column)} ${op} ?::vector ${direction.toUpperCase()}`, [
      literal,
    ]);
  }

  /**
   * Returns a derived query keeping at most `limit` rows per distinct `groupColumn` value
   * using `ROW_NUMBER() OVER (PARTITION BY ... ORDER BY ...)`.
   */
  limitPer(
    groupColumn: string,
    limit: number,
    orderColumn?: string,
    direction: SortDirection = "asc",
  ): QueryBuilder<T> {
    const safeLimit = Math.floor(limit);
    if (!Number.isFinite(safeLimit) || safeLimit < 1) {
      throw new Error("limitPer requires limit >= 1.");
    }
    const inner = this.clone();
    const firstColOrder = inner.orders.find(
      (o): o is { readonly kind: "column"; readonly column: string; readonly direction: SortDirection } =>
        o.kind === "column",
    );
    const ordCol = orderColumn ?? firstColOrder?.column ?? groupColumn;
    const ordDir = orderColumn !== undefined ? direction : (firstColOrder?.direction ?? direction);
    inner.orders.length = 0;
    inner.rawSelects.push({
      sql: `ROW_NUMBER() OVER (PARTITION BY ${this.q(groupColumn)} ORDER BY ${this.q(ordCol)} ${ordDir.toUpperCase()}) AS ${this.q("__tarva_rn")}`,
      params: [],
    });

    const outer = new QueryBuilder<T>(this.db, this.tableName);
    outer.fromSubquery = {
      query: inner as unknown as QueryBuilder<SqlRow>,
      alias: "__tarva_ranked",
    };
    outer.where("__tarva_rn", "<=", safeLimit);
    outer.stripInternalColumns.push("__tarva_rn");
    return outer;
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
    this.orders.push({ kind: "column", column, direction });
    return this;
  }

  orderByRaw(sql: string, params: readonly SqlValue[] = []): this {
    this.orders.push({ kind: "raw", sql, params });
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

  protected toExistsSubquerySql(): { sql: string; params: SqlValue[] } {
    return this.compileSubquerySelect("1");
  }

  protected toCountSubquerySql(): { sql: string; params: SqlValue[] } {
    return this.compileSubquerySelect("COUNT(*)");
  }

  private compileSubquerySelect(selectExpr: string): { sql: string; params: SqlValue[] } {
    const params: SqlValue[] = [];
    let fromSql: string;
    if (this.fromSubquery) {
      const sub = this.fromSubquery.query.toSelectSql();
      fromSql = `(${sub.sql}) AS ${this.q(this.fromSubquery.alias)}`;
      params.push(...sub.params);
    } else if (this.tableAlias) {
      fromSql = `${this.q(this.tableName)} AS ${this.q(this.tableAlias)}`;
    } else {
      fromSql = this.q(this.tableName);
    }
    let sql = `SELECT ${selectExpr} FROM ${fromSql}`;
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
    return { sql, params };
  }

  toSelectSql(): { sql: string; params: SqlValue[] } {
    const params: SqlValue[] = [];
    const selectParts: string[] = [];
    if (this.columns.length === 0) {
      selectParts.push("*");
    } else {
      for (const c of this.columns) {
        selectParts.push(this.q(c));
      }
    }
    for (const raw of this.rawSelects) {
      selectParts.push(raw.sql);
      params.push(...raw.params);
    }
    const selectList = selectParts.join(", ");

    let fromSql: string;
    if (this.fromSubquery) {
      const sub = this.fromSubquery.query.toSelectSql();
      fromSql = `(${sub.sql}) AS ${this.q(this.fromSubquery.alias)}`;
      params.push(...sub.params);
    } else if (this.tableAlias) {
      fromSql = `${this.q(this.tableName)} AS ${this.q(this.tableAlias)}`;
    } else {
      fromSql = this.q(this.tableName);
    }

    let sql = `SELECT ${this.isDistinct ? "DISTINCT " : ""}${selectList} FROM ${fromSql}`;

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
      const orderParts: string[] = [];
      for (const o of this.orders) {
        if (o.kind === "column") {
          orderParts.push(`${this.q(o.column)} ${o.direction.toUpperCase()}`);
        } else {
          orderParts.push(o.sql);
          params.push(...o.params);
        }
      }
      sql += ` ORDER BY ${orderParts.join(", ")}`;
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
    const found =
      this.lockMode !== "none"
        ? await this.db.queryPrimary(sql, params)
        : await this.db.query(sql, params);
    const rows = this.positions ? this.takePositions(found, this.positions) : found;
    if (this.stripInternalColumns.length > 0) {
      const explicitCols = new Set(this.columns);
      const toStrip = this.stripInternalColumns.filter((c) => !explicitCols.has(c));
      if (toStrip.length > 0) {
        return rows.map((row) => {
          const copy: Record<string, unknown> = { ...row };
          for (const col of toStrip) {
            delete copy[col];
          }
          return copy as T;
        });
      }
    }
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
    copy.rawSelects.length = 0;
    copy.orders.length = 0;
    copy.limitValue = undefined;
    copy.offsetValue = undefined;
    const params: SqlValue[] = [];
    let fromSql: string;
    if (copy.fromSubquery) {
      const sub = copy.fromSubquery.query.toSelectSql();
      fromSql = `(${sub.sql}) AS ${this.q(copy.fromSubquery.alias)}`;
      params.push(...sub.params);
    } else if (copy.tableAlias) {
      fromSql = `${this.q(this.tableName)} AS ${this.q(copy.tableAlias)}`;
    } else {
      fromSql = this.q(this.tableName);
    }
    const w = copy.compileWhere(copy.wheres);
    let sql = `SELECT COUNT(${column === "*" ? "*" : this.q(column)}) AS agg FROM ${fromSql}`;
    for (const j of copy.joins) {
      sql += ` ${j.type} JOIN ${this.q(j.table)} ON ${this.q(j.first)} ${j.op} ${this.q(j.second)}`;
    }
    if (w.sql) {
      sql += ` WHERE ${w.sql}`;
      params.push(...w.params);
    }
    const rows = await this.db.query(sql, params);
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

  /**
   * Orders by `column` and reads up to `limit` rows after `after`, with the position of each. PostgreSQL and MySQL
   * keep microseconds and a `Date` does not: going on from a `Date` would repeat rows, or skip them. So the text of
   * the column is read too.
   */
  private async getAfter(
    after: PagePosition | undefined,
    column: string,
    direction: SortDirection,
    limit: number,
  ): Promise<{ readonly rows: readonly T[]; readonly positions: readonly PagePosition[] }> {
    const q = this.clone();
    const col = this.q(column);
    const dialect = this.db.dialect;
    if (after?.exact && typeof after.value === "string") {
      const zone = TIME_TEXT.exec(after.value);
      if (!zone) throw HttpException.badRequest("Invalid pagination cursor.");
      const type = zone[1] === undefined ? "timestamp" : "timestamptz";
      // "::text" first: a driver that sees a time parameter would make a Date of it.
      const value = dialect === "postgres" ? `?::text::${type}` : "?";
      q.whereRaw(`${col} ${direction === "asc" ? ">" : "<"} ${value}`, [after.value]);
    } else if (after) {
      q.where(column, direction === "asc" ? ">" : "<", after.value);
    }
    // An alias of a raw select cannot be used in the select list, and a union needs equal columns.
    const name = column.slice(column.lastIndexOf(".") + 1).toLowerCase();
    const isAlias = this.rawSelects.some(
      (raw) => /\bas\s+["`]?(\w+)["`]?\s*$/i.exec(raw.sql)?.[1]?.toLowerCase() === name,
    );
    if (dialect !== "sqlite" && this.unions.length === 0 && !isAlias) {
      const text = dialect === "postgres" ? `${col}::text` : `CAST(${col} AS CHAR)`;
      q.selectRaw(`${text} AS ${this.q(POSITION_COLUMN)}`);
    }
    const positions: PagePosition[] = [];
    q.positions = { column, found: positions };
    const rows = await q.orderBy(column, direction).limit(limit).get();
    return { rows, positions };
  }

  private takePositions(
    rows: readonly SqlRow[],
    positions: { readonly column: string; readonly found: PagePosition[] },
  ): readonly SqlRow[] {
    const name = positions.column.slice(positions.column.lastIndexOf(".") + 1);
    return rows.map((row) => {
      const { [POSITION_COLUMN]: text, ...rest } = row;
      const value = (rest[name] ?? null) as SqlValue;
      const exact = value instanceof Date && typeof text === "string" && TIME_TEXT.test(text);
      positions.found.push({ value: exact ? text : value, exact });
      return rest;
    });
  }

  /** Keyset cursor pagination on a monotonically ordered column (default `id`). */
  async cursorPaginate(
    perPage = 15,
    cursor?: string | null,
    column = "id",
    direction: SortDirection = "asc",
  ): Promise<CursorPage<T>> {
    const safePerPage = Math.max(1, Math.min(500, Math.floor(perPage)));
    const after = cursor ? decodeCursor(cursor) : undefined;
    const { rows, positions } = await this.getAfter(after, column, direction, safePerPage + 1);
    const hasMore = rows.length > safePerPage;
    const data = hasMore ? rows.slice(0, safePerPage) : rows;
    const nextCursor = hasMore ? encodeCursor(positions[safePerPage - 1]!) : null;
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
    let last: PagePosition | undefined;
    let page = 1;
    while (true) {
      const { rows, positions } = await this.getAfter(last, column, "asc", safeSize);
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
      last = positions[positions.length - 1];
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

  /**
   * Inserts a row unless its key is taken, and returns whether it did. Of several callers at the
   * same moment, one gets `true`.
   */
  async insertOrIgnore(values: Record<string, SqlValue>): Promise<boolean> {
    if (this.db.dialect === "mysql") {
      // INSERT IGNORE would also hide other errors, such as a value that is too long.
      for (let attempt = 1; ; attempt++) {
        try {
          await this.insert(values);
          return true;
        } catch (error) {
          if (isDuplicateKey(error)) return false;
          // MySQL may pick even a single insert to end a deadlock.
          if (!isTransientTransactionError(error) || attempt === 5 || this.db.inTransaction()) throw error;
        }
      }
    }
    const keys = Object.keys(values);
    if (keys.length === 0) throw new Error("Cannot insert an empty row.");
    const cols = keys.map((k) => this.q(k)).join(", ");
    const placeholders = keys.map(() => "?").join(", ");
    const sql = `INSERT INTO ${this.q(this.tableName)} (${cols}) VALUES (${placeholders}) ON CONFLICT DO NOTHING`;
    return (await this.db.execute(sql, keys.map((k) => values[k]!))).affectedRows > 0;
  }

  /** Compiles `INSERT INTO <table> (<columns>) <subquery>` SQL and parameters. */
  toInsertUsingSql(
    columns: readonly string[],
    subquery: QueryBuilder<SqlRow>,
  ): { sql: string; params: SqlValue[] } {
    if (columns.length === 0) {
      throw new Error("insertUsing requires at least one column.");
    }
    const cols = columns.map((c) => this.q(c)).join(", ");
    const sub = subquery.toSelectSql();
    return {
      sql: `INSERT INTO ${this.q(this.tableName)} (${cols}) ${sub.sql}`,
      params: sub.params,
    };
  }

  /** Inserts rows produced by `subquery` (`INSERT INTO <table> (<columns>) SELECT ...`). */
  async insertUsing(
    columns: readonly string[],
    subquery: QueryBuilder<SqlRow>,
  ): Promise<SqlExecResult> {
    const { sql, params } = this.toInsertUsingSql(columns, subquery);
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
      if (toUpdate.length === 0) {
        return { affectedRows: (await this.insertOrIgnore(values)) ? 1 : 0 };
      }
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

function isDuplicateKey(error: unknown): boolean {
  for (let e = error; typeof e === "object" && e !== null; e = (e as { cause?: unknown }).cause) {
    const { code, errno } = e as { code?: unknown; errno?: unknown };
    if (code === "ER_DUP_ENTRY" || errno === 1062) return true;
  }
  return false;
}

function encodeCursor({ value, exact }: PagePosition): string {
  const payload = exact ? { v: value, exact } : { v: value };
  return Buffer.from(JSON.stringify(payload), "utf8").toString("base64url");
}

function decodeCursor(cursor: string): PagePosition {
  try {
    const parsed = JSON.parse(Buffer.from(cursor, "base64url").toString("utf8")) as {
      v: SqlValue;
      exact?: unknown;
    };
    return { value: parsed.v, exact: parsed.exact === true };
  } catch {
    throw HttpException.badRequest("Invalid pagination cursor.");
  }
}
