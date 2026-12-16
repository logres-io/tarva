import { Current, SystemClock, type Clock } from "@tarva/core";
import type { Database } from "./database.js";
import { quoteIdent, type SqlDialect, type SqlValue } from "./driver.js";

export interface ColumnBuilder {
  nullable(): this;
  default(value: SqlValue): this;
  unique(): this;
  index(): this;
  primary(): this;
  references(table: string, column?: string, onDelete?: "CASCADE" | "SET NULL" | "RESTRICT"): this;
}

interface ColumnSpec {
  name: string;
  sqlType: string;
  isAutoIncrementPk?: boolean;
  isNullable: boolean;
  hasDefault: boolean;
  defaultValue?: SqlValue;
  isUnique: boolean;
  isPrimary: boolean;
  isIndexed: boolean;
  fk?: { table: string; column: string; onDelete?: string };
}

class BlueprintColumn implements ColumnBuilder {
  constructor(readonly spec: ColumnSpec) {}
  nullable(): this {
    this.spec.isNullable = true;
    return this;
  }
  default(value: SqlValue): this {
    this.spec.hasDefault = true;
    this.spec.defaultValue = value;
    return this;
  }
  unique(): this {
    this.spec.isUnique = true;
    return this;
  }
  index(): this {
    this.spec.isIndexed = true;
    return this;
  }
  primary(): this {
    this.spec.isPrimary = true;
    return this;
  }
  references(
    table: string,
    column = "id",
    onDelete?: "CASCADE" | "SET NULL" | "RESTRICT",
  ): this {
    this.spec.fk = { table, column, onDelete };
    return this;
  }
}

export class Blueprint {
  readonly columns: ColumnSpec[] = [];
  readonly indexes: Array<{ name: string; columns: string[]; unique: boolean }> = [];
  readonly dropColumns: string[] = [];

  constructor(
    readonly tableName: string,
    readonly dialect: SqlDialect,
  ) {}

  private add(name: string, sqlType: string, isAutoIncrementPk = false): ColumnBuilder {
    const spec: ColumnSpec = {
      name,
      sqlType,
      isAutoIncrementPk,
      isNullable: false,
      hasDefault: false,
      isUnique: false,
      isPrimary: isAutoIncrementPk,
      isIndexed: false,
    };
    this.columns.push(spec);
    return new BlueprintColumn(spec);
  }

  id(name = "id"): ColumnBuilder {
    if (this.dialect === "sqlite") return this.add(name, "INTEGER PRIMARY KEY AUTOINCREMENT", true);
    if (this.dialect === "postgres") return this.add(name, "BIGSERIAL PRIMARY KEY", true);
    return this.add(name, "BIGINT AUTO_INCREMENT PRIMARY KEY", true);
  }

  ulid(name = "id"): ColumnBuilder {
    return this.add(name, this.dialect === "sqlite" ? "TEXT" : "CHAR(26)");
  }

  uuid(name = "id"): ColumnBuilder {
    return this.add(name, this.dialect === "postgres" ? "UUID" : "CHAR(36)");
  }

  string(name: string, length = 255): ColumnBuilder {
    return this.add(name, this.dialect === "sqlite" ? "TEXT" : `VARCHAR(${length})`);
  }

  text(name: string): ColumnBuilder {
    return this.add(name, "TEXT");
  }

  integer(name: string): ColumnBuilder {
    return this.add(name, "INTEGER");
  }

  bigInteger(name: string): ColumnBuilder {
    return this.add(name, this.dialect === "sqlite" ? "INTEGER" : "BIGINT");
  }

  boolean(name: string): ColumnBuilder {
    return this.add(name, this.dialect === "sqlite" ? "INTEGER" : "BOOLEAN");
  }

  decimal(name: string, precision = 10, scale = 2): ColumnBuilder {
    return this.add(name, `DECIMAL(${precision}, ${scale})`);
  }

  timestamp(name: string): ColumnBuilder {
    if (this.dialect === "postgres") return this.add(name, "TIMESTAMPTZ");
    if (this.dialect === "mysql") return this.add(name, "DATETIME(6)");
    return this.add(name, "TEXT");
  }

  json(name: string): ColumnBuilder {
    if (this.dialect === "postgres") return this.add(name, "JSONB");
    if (this.dialect === "mysql") return this.add(name, "JSON");
    return this.add(name, "TEXT");
  }

  /** Adds a NOT NULL DEFAULT 1 optimistic locking version column (`version`). */
  version(name = "version"): ColumnBuilder {
    return this.bigInteger(name).default(1);
  }

  timestamps(): void {
    this.timestamp("created_at").nullable();
    this.timestamp("updated_at").nullable();
  }

  softDeletes(name = "deleted_at"): ColumnBuilder {
    return this.timestamp(name).nullable();
  }

  index(columns: string | readonly string[], name?: string): this {
    const cols = Array.isArray(columns) ? [...columns] : [columns];
    const idxName = name ?? `idx_${this.tableName}_${cols.join("_")}`;
    this.indexes.push({ name: idxName, columns: cols, unique: false });
    return this;
  }

  unique(columns: string | readonly string[], name?: string): this {
    const cols = Array.isArray(columns) ? [...columns] : [columns];
    const idxName = name ?? `uq_${this.tableName}_${cols.join("_")}`;
    this.indexes.push({ name: idxName, columns: cols, unique: true });
    return this;
  }

  dropColumn(name: string): this {
    this.dropColumns.push(name);
    return this;
  }

  compileCreate(): string[] {
    const q = (id: string) => quoteIdent(this.dialect, id);
    const defs = this.columns.map((c) => this.compileColumn(c));
    const stmts = [`CREATE TABLE ${q(this.tableName)} (${defs.join(", ")})`];
    for (const c of this.columns) {
      if (c.isIndexed) {
        stmts.push(
          `CREATE INDEX ${q(`idx_${this.tableName}_${c.name}`)} ON ${q(this.tableName)} (${q(c.name)})`,
        );
      }
    }
    for (const idx of this.indexes) {
      const cols = idx.columns.map((c) => q(c)).join(", ");
      stmts.push(
        `CREATE ${idx.unique ? "UNIQUE " : ""}INDEX ${q(idx.name)} ON ${q(this.tableName)} (${cols})`,
      );
    }
    return stmts;
  }

  compileAlter(): string[] {
    const q = (id: string) => quoteIdent(this.dialect, id);
    const stmts: string[] = [];
    for (const c of this.columns) {
      stmts.push(`ALTER TABLE ${q(this.tableName)} ADD COLUMN ${this.compileColumn(c)}`);
    }
    for (const col of this.dropColumns) {
      stmts.push(`ALTER TABLE ${q(this.tableName)} DROP COLUMN ${q(col)}`);
    }
    for (const idx of this.indexes) {
      const cols = idx.columns.map((c) => q(c)).join(", ");
      stmts.push(
        `CREATE ${idx.unique ? "UNIQUE " : ""}INDEX ${q(idx.name)} ON ${q(this.tableName)} (${cols})`,
      );
    }
    return stmts;
  }

  private compileColumn(c: ColumnSpec): string {
    const q = (id: string) => quoteIdent(this.dialect, id);
    if (c.isAutoIncrementPk) {
      return `${q(c.name)} ${c.sqlType}`;
    }
    const parts = [q(c.name), c.sqlType];
    if (c.isPrimary) parts.push("PRIMARY KEY");
    parts.push(c.isNullable ? "NULL" : "NOT NULL");
    if (c.isUnique) parts.push("UNIQUE");
    if (c.hasDefault) parts.push(`DEFAULT ${formatDefault(this.dialect, c.defaultValue ?? null)}`);
    if (c.fk) {
      let fk = `REFERENCES ${q(c.fk.table)} (${q(c.fk.column)})`;
      if (c.fk.onDelete) fk += ` ON DELETE ${c.fk.onDelete}`;
      parts.push(fk);
    }
    return parts.join(" ");
  }
}

function formatDefault(dialect: SqlDialect, value: SqlValue): string {
  if (value === null) return "NULL";
  if (typeof value === "number" || typeof value === "bigint") return String(value);
  if (typeof value === "boolean") {
    return dialect === "sqlite" ? (value ? "1" : "0") : value ? "TRUE" : "FALSE";
  }
  if (value instanceof Date) return `'${value.toISOString().replace(/'/g, "''")}'`;
  return `'${String(value).replace(/'/g, "''")}'`;
}

export class Schema {
  constructor(private readonly db: Database) {}

  async create(tableName: string, define: (t: Blueprint) => void): Promise<void> {
    const bp = new Blueprint(tableName, this.db.dialect);
    define(bp);
    for (const sql of bp.compileCreate()) {
      await this.db.execute(sql);
    }
  }

  async table(tableName: string, define: (t: Blueprint) => void): Promise<void> {
    const bp = new Blueprint(tableName, this.db.dialect);
    define(bp);
    for (const sql of bp.compileAlter()) {
      await this.db.execute(sql);
    }
  }

  async dropIfExists(tableName: string): Promise<void> {
    await this.db.execute(`DROP TABLE IF EXISTS ${quoteIdent(this.db.dialect, tableName)}`);
  }

  async hasTable(tableName: string): Promise<boolean> {
    if (this.db.dialect === "sqlite") {
      const rows = await this.db.query(
        "SELECT name FROM sqlite_master WHERE type = 'table' AND name = ?",
        [tableName],
      );
      return rows.length > 0;
    }
    if (this.db.dialect === "postgres") {
      const rows = await this.db.query(
        "SELECT tablename FROM pg_tables WHERE schemaname = current_schema() AND tablename = ?",
        [tableName],
      );
      return rows.length > 0;
    }
    const rows = await this.db.query(
      "SELECT table_name FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = ?",
      [tableName],
    );
    return rows.length > 0;
  }
}

export interface Migration {
  readonly id: string;
  up(schema: Schema, db: Database): Promise<void>;
}

/**
 * Forward-only transactional schema migrator.
 * Follows Tarva's no-down-migrations rule: every change is an idempotent forward step.
 */
export class Migrator {
  private readonly schema: Schema;

  constructor(
    private readonly db: Database,
    private readonly migrations: readonly Migration[],
    private readonly tableName = "tarva_migrations",
    private readonly clock?: Clock,
  ) {
    this.schema = new Schema(db);
  }

  private async ensureTable(): Promise<void> {
    if (await this.schema.hasTable(this.tableName)) return;
    await this.schema.create(this.tableName, (t) => {
      t.string("id", 191).primary();
      t.integer("batch");
      t.timestamp("applied_at");
    });
  }

  async applied(): Promise<readonly string[]> {
    await this.ensureTable();
    const rows = await this.db
      .table(this.tableName)
      .select("id")
      .orderBy("id", "asc")
      .get();
    return rows.map((r) => String(r["id"]));
  }

  async pending(): Promise<readonly Migration[]> {
    const done = new Set(await this.applied());
    return this.migrations.filter((m) => !done.has(m.id));
  }

  async migrate(clock?: Clock): Promise<readonly string[]> {
    await this.ensureTable();
    const todo = await this.pending();
    if (todo.length === 0) return [];
    const maxBatch = (await this.db.table(this.tableName).max("batch")) ?? 0;
    const batch = maxBatch + 1;
    const ran: string[] = [];
    const activeClock = clock ?? this.clock ?? (Current.hasApp() ? Current.app().clock : SystemClock);

    for (const m of todo) {
      await this.db.transaction(async () => {
        await m.up(this.schema, this.db);
        await this.db.table(this.tableName).insert({
          id: m.id,
          batch,
          applied_at: activeClock.now().toISOString(),
        });
      });
      ran.push(m.id);
    }
    return ran;
  }
}
