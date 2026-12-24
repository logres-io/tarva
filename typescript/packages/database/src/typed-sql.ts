import { HttpException } from "@tarvajs/core";
import { DB, type Database } from "./database.js";
import type { SqlExecResult, SqlRow, SqlValue } from "./driver.js";

export type QueryParamValue = SqlValue | readonly SqlValue[];
export type QueryParams = Record<string, QueryParamValue>;

export interface ParsedNamedSql {
  readonly parts: readonly string[];
  readonly paramNames: readonly string[];
  readonly uniqueParams: ReadonlySet<string>;
}

/**
 * Parses a SQL template with `:name` parameters while safely ignoring:
 * - single-quoted string literals (`'hello :notparam'`)
 * - double-quoted identifiers (`":notparam"`)
 * - PostgreSQL type casts (`created_at::timestamptz`)
 * - `--` line comments and block comments.
 */
export function parseNamedSql(sql: string): ParsedNamedSql {
  const parts: string[] = [];
  const paramNames: string[] = [];
  const uniqueParams = new Set<string>();

  let chunk = "";
  let i = 0;
  while (i < sql.length) {
    const ch = sql[i]!;
    const next = sql[i + 1];

    // Single-quoted literal
    if (ch === "'") {
      chunk += ch;
      i++;
      while (i < sql.length) {
        const c = sql[i]!;
        chunk += c;
        i++;
        if (c === "'") {
          if (sql[i] === "'") {
            chunk += "'";
            i++;
          } else {
            break;
          }
        }
      }
      continue;
    }

    // Double-quoted identifier
    if (ch === '"') {
      chunk += ch;
      i++;
      while (i < sql.length) {
        const c = sql[i]!;
        chunk += c;
        i++;
        if (c === '"') {
          if (sql[i] === '"') {
            chunk += '"';
            i++;
          } else {
            break;
          }
        }
      }
      continue;
    }

    // Line comment
    if (ch === "-" && next === "-") {
      chunk += "--";
      i += 2;
      while (i < sql.length && sql[i] !== "\n") {
        chunk += sql[i]!;
        i++;
      }
      continue;
    }

    // Block comment
    if (ch === "/" && next === "*") {
      chunk += "/*";
      i += 2;
      while (i < sql.length) {
        if (sql[i] === "*" && sql[i + 1] === "/") {
          chunk += "*/";
          i += 2;
          break;
        }
        chunk += sql[i]!;
        i++;
      }
      continue;
    }

    // PostgreSQL cast `::type`
    if (ch === ":" && next === ":") {
      chunk += "::";
      i += 2;
      continue;
    }

    // Named parameter `:ident`
    if (ch === ":" && next !== undefined && /[a-zA-Z_]/.test(next)) {
      let j = i + 1;
      while (j < sql.length && /[a-zA-Z0-9_]/.test(sql[j]!)) {
        j++;
      }
      const name = sql.slice(i + 1, j);
      parts.push(chunk);
      chunk = "";
      paramNames.push(name);
      uniqueParams.add(name);
      i = j;
      continue;
    }

    chunk += ch;
    i++;
  }
  parts.push(chunk);
  return { parts, paramNames, uniqueParams };
}

export function bindNamedSql(
  parsed: ParsedNamedSql,
  params: QueryParams,
): { sql: string; values: SqlValue[] } {
  for (const required of parsed.uniqueParams) {
    if (!(required in params)) {
      throw new Error(`Missing required SQL parameter ":${required}".`);
    }
  }
  for (const supplied of Object.keys(params)) {
    if (!parsed.uniqueParams.has(supplied)) {
      throw new Error(`Unexpected SQL parameter ":${supplied}" not present in query.`);
    }
  }

  let sql = parsed.parts[0] ?? "";
  const values: SqlValue[] = [];
  for (let i = 0; i < parsed.paramNames.length; i++) {
    const name = parsed.paramNames[i]!;
    const val = params[name]!;
    if (Array.isArray(val)) {
      if (val.length === 0) {
        throw new Error(`Array SQL parameter ":${name}" cannot be empty.`);
      }
      sql += val.map(() => "?").join(", ");
      for (const item of val) {
        values.push(item as SqlValue);
      }
    } else {
      sql += "?";
      values.push(val as SqlValue);
    }
    sql += parsed.parts[i + 1] ?? "";
  }
  return { sql, values };
}

export interface TypedSelectQuery<P extends QueryParams, R> {
  readonly kind: "select";
  readonly sql: string;
  readonly map?: (row: SqlRow) => R;
}

export interface TypedFirstQuery<P extends QueryParams, R> {
  readonly kind: "first" | "firstOrFail";
  readonly sql: string;
  readonly map?: (row: SqlRow) => R;
}

export interface TypedExecQuery<P extends QueryParams> {
  readonly kind: "execute";
  readonly sql: string;
}

export type TypedQuerySpec =
  | TypedSelectQuery<QueryParams, unknown>
  | TypedFirstQuery<QueryParams, unknown>
  | TypedExecQuery<QueryParams>;

export const sqlQuery = {
  select<P extends QueryParams = Record<string, never>, R = SqlRow>(
    sql: string,
    map?: (row: SqlRow) => R,
  ): TypedSelectQuery<P, R> {
    return { kind: "select", sql, map };
  },
  first<P extends QueryParams = Record<string, never>, R = SqlRow>(
    sql: string,
    map?: (row: SqlRow) => R,
  ): TypedFirstQuery<P, R> {
    return { kind: "first", sql, map };
  },
  firstOrFail<P extends QueryParams = Record<string, never>, R = SqlRow>(
    sql: string,
    map?: (row: SqlRow) => R,
  ): TypedFirstQuery<P, R> {
    return { kind: "firstOrFail", sql, map };
  },
  execute<P extends QueryParams = Record<string, never>>(sql: string): TypedExecQuery<P> {
    return { kind: "execute", sql };
  },
} as const;

type CompiledQuery<S> = S extends TypedSelectQuery<infer P, infer R>
  ? (params: P, db?: Database) => Promise<readonly R[]>
  : S extends TypedFirstQuery<infer P, infer R>
    ? S["kind"] extends "firstOrFail"
      ? (params: P, db?: Database) => Promise<R>
      : (params: P, db?: Database) => Promise<R | undefined>
    : S extends TypedExecQuery<infer P>
      ? (params: P, db?: Database) => Promise<SqlExecResult>
      : never;

/**
 * Compiles a named repository of typed SQL queries (TypeScript counterpart to
 * Tarva Java's `@SqlQueries` processor). Pre-parses `:param` templates once at
 * definition time, expands `IN (:ids)` arrays, validates parameters strictly,
 * and participates automatically in active `DB.transaction(...)` scopes.
 */
export function defineQueries<const T extends Record<string, TypedQuerySpec>>(
  specs: T,
): { readonly [K in keyof T]: CompiledQuery<T[K]> } {
  const compiled: Record<string, unknown> = {};

  for (const [name, spec] of Object.entries(specs)) {
    const parsed = parseNamedSql(spec.sql);

    if (spec.kind === "execute") {
      compiled[name] = async (params: QueryParams = {}, db?: Database): Promise<SqlExecResult> => {
        const { sql, values } = bindNamedSql(parsed, params);
        return (db ?? DB.current()).execute(sql, values);
      };
    } else if (spec.kind === "select") {
      const mapper = spec.map;
      compiled[name] = async (params: QueryParams = {}, db?: Database): Promise<readonly unknown[]> => {
        const { sql, values } = bindNamedSql(parsed, params);
        const rows = await (db ?? DB.current()).query(sql, values);
        return mapper ? rows.map(mapper) : rows;
      };
    } else if (spec.kind === "first") {
      const mapper = spec.map;
      compiled[name] = async (params: QueryParams = {}, db?: Database): Promise<unknown> => {
        const { sql, values } = bindNamedSql(parsed, params);
        const rows = await (db ?? DB.current()).query(sql, values);
        const row = rows[0];
        if (!row) return undefined;
        return mapper ? mapper(row) : row;
      };
    } else {
      const mapper = spec.map;
      compiled[name] = async (params: QueryParams = {}, db?: Database): Promise<unknown> => {
        const { sql, values } = bindNamedSql(parsed, params);
        const rows = await (db ?? DB.current()).query(sql, values);
        const row = rows[0];
        if (!row) throw HttpException.notFound(`Query "${name}" returned no rows.`);
        return mapper ? mapper(row) : row;
      };
    }
  }

  return compiled as { readonly [K in keyof T]: CompiledQuery<T[K]> };
}
