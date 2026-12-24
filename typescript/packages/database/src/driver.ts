export type SqlDialect = "sqlite" | "postgres" | "mysql";

export type SqlValue = string | number | bigint | boolean | Uint8Array | Date | null;
export type SqlRow = Record<string, unknown>;

export interface SqlExecResult {
  readonly affectedRows: number;
  readonly lastInsertRowid?: number | bigint;
}

export interface SqlExecutor {
  readonly dialect: SqlDialect;
  query(sql: string, params?: readonly SqlValue[]): Promise<readonly SqlRow[]>;
  execute(sql: string, params?: readonly SqlValue[]): Promise<SqlExecResult>;
}

export interface SqlTransaction extends SqlExecutor {
  commit(): Promise<void>;
  rollback(): Promise<void>;
  savepoint(name: string): Promise<void>;
  releaseSavepoint(name: string): Promise<void>;
  rollbackToSavepoint(name: string): Promise<void>;
}

export interface SqlDriver extends SqlExecutor {
  readonly engine: string;
  beginTransaction(): Promise<SqlTransaction>;
  close(): Promise<void>;
}

/**
 * Lets one transaction at a time use a driver's only connection (SQLite). Transactions and writes
 * of other requests wait for `busy`, so they neither fail nor become part of that transaction.
 */
export class TransactionGate {
  /** Settles when the open transaction ends; `undefined` when there is none. */
  busy: Promise<void> | undefined;

  /** Waits for its turn and returns the function that ends it. */
  async enter(): Promise<() => void> {
    while (this.busy) await this.busy;
    let leave!: () => void;
    this.busy = new Promise((resolve) => {
      leave = () => {
        this.busy = undefined;
        resolve();
      };
    });
    return leave;
  }
}

/**
 * Safely quotes a SQL identifier (`table` or `table.column`) for the target dialect.
 * Rejects empty segments or embedded NUL bytes.
 */
export function quoteIdent(dialect: SqlDialect, ident: string): string {
  if (ident === "*") return "*";
  return ident
    .split(".")
    .map((part) => {
      if (part === "*") return "*";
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

/**
 * Translates positional `?` placeholders to PostgreSQL `$1, $2, ...` while
 * skipping single-quoted literals, double-quoted identifiers, `--` line comments,
 * and block comments.
 */
export function translatePlaceholders(dialect: SqlDialect, sql: string): string {
  if (dialect !== "postgres") return sql;
  let out = "";
  let index = 1;
  let i = 0;
  while (i < sql.length) {
    const ch = sql[i]!;
    const next = sql[i + 1];
    // Single-quoted string literal
    if (ch === "'") {
      out += ch;
      i++;
      while (i < sql.length) {
        const c = sql[i]!;
        out += c;
        i++;
        if (c === "'") {
          if (sql[i] === "'") {
            out += "'";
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
      out += ch;
      i++;
      while (i < sql.length) {
        const c = sql[i]!;
        out += c;
        i++;
        if (c === '"') {
          if (sql[i] === '"') {
            out += '"';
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
      out += "--";
      i += 2;
      while (i < sql.length && sql[i] !== "\n") {
        out += sql[i]!;
        i++;
      }
      continue;
    }
    // Block comment
    if (ch === "/" && next === "*") {
      out += "/*";
      i += 2;
      while (i < sql.length) {
        if (sql[i] === "*" && sql[i + 1] === "/") {
          out += "*/";
          i += 2;
          break;
        }
        out += sql[i]!;
        i++;
      }
      continue;
    }
    if (ch === "?") {
      out += `$${index++}`;
      i++;
      continue;
    }
    out += ch;
    i++;
  }
  return out;
}

const ISO_TIMESTAMP = /^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d\.\d{3}Z$/;

/**
 * Prepares a value for a timestamp column. An ISO string becomes a `Date`, which each driver sends in
 * the form its database takes; MySQL refuses ISO strings. Any other value stays as it is.
 */
export function toSqlTimestamp(value: SqlValue): SqlValue {
  return typeof value === "string" && ISO_TIMESTAMP.test(value) ? new Date(value) : value;
}

/** Reads a timestamp column as an ISO string. Drivers return a `Date` or text, by database. */
export function fromSqlTimestamp(value: unknown): string {
  return value instanceof Date ? value.toISOString() : String(value);
}

export function normalizeSqlParam(dialect: SqlDialect, value: SqlValue): unknown {
  if (value === null) return null;
  if (value instanceof Date) {
    const iso = value.toISOString();
    // MySQL refuses the "T" and "Z". Its DATETIME has no time zone, so it always holds UTC.
    return dialect === "mysql" ? iso.slice(0, -1).replace("T", " ") : iso;
  }
  if (typeof value === "boolean") {
    return dialect === "sqlite" ? (value ? 1 : 0) : value;
  }
  if (typeof value === "bigint") {
    return Number.isSafeInteger(Number(value)) ? Number(value) : value.toString();
  }
  return value;
}
