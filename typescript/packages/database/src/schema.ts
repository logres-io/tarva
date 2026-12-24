import { Current, SystemClock, type Clock } from "@tarvajs/core";
import type { Database } from "./database.js";
import { normalizeSqlParam, quoteIdent, type SqlDialect, type SqlRow, type SqlValue } from "./driver.js";

export interface ColumnBuilder {
  nullable(): this;
  default(value: SqlValue): this;
  unique(): this;
  index(): this;
  primary(): this;
  references(table: string, column?: string, onDelete?: "CASCADE" | "SET NULL" | "RESTRICT"): this;
  /** Marks this column definition as modifying an existing column inside `schema.alter` / `schema.table`. */
  change(): this;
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
  isChange: boolean;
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
  change(): this {
    this.spec.isChange = true;
    return this;
  }
}

export class Blueprint {
  readonly columns: ColumnSpec[] = [];
  readonly indexes: Array<{ name: string; columns: string[]; unique: boolean }> = [];
  readonly dropColumns: string[] = [];
  readonly renameColumns: Array<{ from: string; to: string }> = [];
  readonly dropIndexes: string[] = [];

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
      isChange: false,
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

  /** Text of any length. MySQL's TEXT, which `text()` uses, holds 64 KB. */
  longText(name: string): ColumnBuilder {
    return this.add(name, this.dialect === "mysql" ? "LONGTEXT" : "TEXT");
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

  renameColumn(from: string, to: string): this {
    this.renameColumns.push({ from, to });
    return this;
  }

  dropIndex(name: string): this {
    this.dropIndexes.push(name);
    return this;
  }

  hasChanges(): boolean {
    return this.columns.some((c) => c.isChange);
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
      if (c.isChange) {
        if (this.dialect === "postgres") {
          stmts.push(
            `ALTER TABLE ${q(this.tableName)} ALTER COLUMN ${q(c.name)} TYPE ${c.sqlType}`,
          );
          stmts.push(
            `ALTER TABLE ${q(this.tableName)} ALTER COLUMN ${q(c.name)} ${c.isNullable ? "DROP NOT NULL" : "SET NOT NULL"}`,
          );
          if (c.hasDefault) {
            stmts.push(
              `ALTER TABLE ${q(this.tableName)} ALTER COLUMN ${q(c.name)} SET DEFAULT ${formatDefault(this.dialect, c.defaultValue ?? null)}`,
            );
          }
        } else if (this.dialect === "mysql") {
          stmts.push(`ALTER TABLE ${q(this.tableName)} MODIFY COLUMN ${this.compileColumn(c)}`);
        } else {
          throw new Error(
            `SQLite column change() on "${this.tableName}.${c.name}" requires Schema.alter() / Schema.table() table rebuild.`,
          );
        }
      } else {
        stmts.push(`ALTER TABLE ${q(this.tableName)} ADD COLUMN ${this.compileColumn(c)}`);
      }
      if (c.isIndexed) {
        stmts.push(
          `CREATE INDEX ${q(`idx_${this.tableName}_${c.name}`)} ON ${q(this.tableName)} (${q(c.name)})`,
        );
      }
    }
    for (const r of this.renameColumns) {
      stmts.push(
        `ALTER TABLE ${q(this.tableName)} RENAME COLUMN ${q(r.from)} TO ${q(r.to)}`,
      );
    }
    for (const col of this.dropColumns) {
      stmts.push(`ALTER TABLE ${q(this.tableName)} DROP COLUMN ${q(col)}`);
    }
    for (const idxName of this.dropIndexes) {
      if (this.dialect === "mysql") {
        stmts.push(`DROP INDEX ${q(idxName)} ON ${q(this.tableName)}`);
      } else {
        stmts.push(`DROP INDEX IF EXISTS ${q(idxName)}`);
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

  compileColumn(c: ColumnSpec): string {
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
  if (value instanceof Date) return `'${String(normalizeSqlParam(dialect, value))}'`;
  return `'${String(value).replace(/'/g, "''")}'`;
}

function formatPostgresColumnType(row: SqlRow): string {
  const dataType = String(row["data_type"] ?? "").toLowerCase();
  const udtName = String(row["udt_name"] ?? "");
  const charLen = row["character_maximum_length"];
  const numPrec = row["numeric_precision"];
  const numScale = row["numeric_scale"];

  if (dataType === "character varying" && charLen !== null && charLen !== undefined) {
    return `VARCHAR(${Number(charLen)})`;
  }
  if (dataType === "character" && charLen !== null && charLen !== undefined) {
    return `CHAR(${Number(charLen)})`;
  }
  if (dataType === "numeric" && numPrec !== null && numPrec !== undefined) {
    return `NUMERIC(${Number(numPrec)}, ${Number(numScale ?? 0)})`;
  }
  if (dataType === "timestamp with time zone") return "TIMESTAMPTZ";
  if (dataType === "timestamp without time zone") return "TIMESTAMP";
  if (dataType === "user-defined" && udtName) return udtName;
  if (dataType) return dataType.toUpperCase();
  return udtName ? udtName.toUpperCase() : "TEXT";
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
    return this.alter(tableName, define);
  }

  /**
   * Alters an existing table. On SQLite, when any column uses `.change()`, performs a
   * transactional table rebuild (create temp table, copy surviving columns, drop old table,
   * rename temp table, and recreate indexes).
   */
  async alter(tableName: string, define: (t: Blueprint) => void): Promise<void> {
    const bp = new Blueprint(tableName, this.db.dialect);
    define(bp);
    if (this.db.dialect === "sqlite" && bp.hasChanges()) {
      await this.rebuildSqliteTable(tableName, bp);
      return;
    }
    for (const sql of bp.compileAlter()) {
      await this.db.execute(sql);
    }
  }

  /**
   * Produces a deterministic SQL DDL dump of the current schema (tables and indexes)
   * for SQLite, PostgreSQL, and MySQL.
   */
  async dumpSql(): Promise<string> {
    if (this.db.dialect === "sqlite") {
      const rows = await this.db.query(
        "SELECT sql FROM sqlite_master WHERE sql IS NOT NULL AND name NOT LIKE 'sqlite\\_%' ESCAPE '\\' ORDER BY CASE type WHEN 'table' THEN 0 WHEN 'index' THEN 1 WHEN 'trigger' THEN 2 WHEN 'view' THEN 3 ELSE 4 END, name ASC",
      );
      return rows
        .map((r) => String(r["sql"]).trim().replace(/;+$/, "") + ";\n")
        .join("");
    }

    if (this.db.dialect === "postgres") {
      const q = (id: string) => quoteIdent("postgres", id);
      const tables = await this.db.query(
        "SELECT table_name FROM information_schema.tables WHERE table_schema = current_schema() AND table_type = 'BASE TABLE' ORDER BY table_name ASC",
      );
      const statements: string[] = [];
      for (const tRow of tables) {
        const tableName = String(tRow["table_name"]);
        const cols = await this.db.query(
          "SELECT column_name, data_type, udt_name, character_maximum_length, numeric_precision, numeric_scale, is_nullable, column_default FROM information_schema.columns WHERE table_schema = current_schema() AND table_name = ? ORDER BY ordinal_position ASC",
          [tableName],
        );
        const colDefs = cols.map((c) => {
          const name = q(String(c["column_name"]));
          const typeSql = formatPostgresColumnType(c);
          const nullable = String(c["is_nullable"]).toUpperCase() === "YES" ? "NULL" : "NOT NULL";
          const dflt = c["column_default"];
          const dfltSql =
            dflt !== null && dflt !== undefined && String(dflt).length > 0
              ? ` DEFAULT ${String(dflt)}`
              : "";
          return `${name} ${typeSql} ${nullable}${dfltSql}`;
        });
        statements.push(`CREATE TABLE ${q(tableName)} (${colDefs.join(", ")});\n`);
      }

      const indexes = await this.db.query(
        "SELECT indexname, indexdef FROM pg_indexes WHERE schemaname = current_schema() ORDER BY tablename ASC, indexname ASC",
      );
      for (const idxRow of indexes) {
        const def = idxRow["indexdef"];
        if (typeof def === "string" && def.trim().length > 0) {
          statements.push(`${def.trim().replace(/;+$/, "")};\n`);
        }
      }
      return statements.join("");
    }

    const q = (id: string) => quoteIdent("mysql", id);
    const tables = await this.db.query(
      "SELECT table_name FROM information_schema.tables WHERE table_schema = DATABASE() AND table_type = 'BASE TABLE' ORDER BY table_name ASC",
    );
    const statements: string[] = [];
    for (const tRow of tables) {
      const tableName = String(tRow["table_name"]);
      const cols = await this.db.query(
        "SELECT column_name, column_type, is_nullable, column_default FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = ? ORDER BY ordinal_position ASC",
        [tableName],
      );
      const colDefs = cols.map((c) => {
        const name = q(String(c["column_name"]));
        const typeSql = String(c["column_type"]);
        const nullable = String(c["is_nullable"]).toUpperCase() === "YES" ? "NULL" : "NOT NULL";
        const dflt = c["column_default"];
        const dfltSql =
          dflt !== null && dflt !== undefined ? ` DEFAULT ${String(dflt)}` : "";
        return `${name} ${typeSql} ${nullable}${dfltSql}`;
      });
      statements.push(`CREATE TABLE ${q(tableName)} (${colDefs.join(", ")});\n`);
    }
    return statements.join("");
  }

  private async rebuildSqliteTable(tableName: string, bp: Blueprint): Promise<void> {
    const q = (id: string) => quoteIdent("sqlite", id);
    const canToggleFk = !this.db.inTransaction();
    let fkWasOn = false;
    if (canToggleFk) {
      const fkRows = await this.db.query("PRAGMA foreign_keys");
      fkWasOn = Number(fkRows[0]?.["foreign_keys"] ?? 0) !== 0;
      if (fkWasOn) {
        await this.db.execute("PRAGMA foreign_keys = OFF");
      }
    }

    try {
      await this.db.transaction(async () => {
        const existing = await this.db.query(
          'SELECT name, type, "notnull" AS not_null, dflt_value, pk, hidden FROM pragma_table_xinfo(?)',
          [tableName],
        );
        if (existing.length === 0) {
          throw new Error(`Table "${tableName}" does not exist.`);
        }

        const tableMaster = await this.db.query(
          "SELECT sql FROM sqlite_master WHERE type = 'table' AND name = ?",
          [tableName],
        );
        const origTableSql = String(tableMaster[0]?.["sql"] ?? "");
        const hasAutoincrement = /\bAUTOINCREMENT\b/i.test(origTableSql);

        // Capture existing single-column UNIQUE constraints (autoindexes with origin = 'u')
        const singleUniqueCols = new Set<string>();
        const idxList = await this.db.query(`PRAGMA index_list(${q(tableName)})`);
        for (const row of idxList) {
          if (String(row["origin"] ?? "") === "u") {
            const idxName = String(row["name"]);
            const info = await this.db.query(`PRAGMA index_info(${q(idxName)})`);
            if (info.length === 1 && info[0]?.["name"]) {
              singleUniqueCols.add(String(info[0]["name"]).toLowerCase());
            }
          }
        }

        // Capture explicit CREATE [UNIQUE] INDEX definitions and their columns before dropping
        const savedIndexes: Array<{ name: string; sql: string; columns: string[] }> = [];
        const idxRows = await this.db.query(
          "SELECT name, sql FROM sqlite_master WHERE type = 'index' AND tbl_name = ? AND sql IS NOT NULL ORDER BY name ASC",
          [tableName],
        );
        for (const row of idxRows) {
          const name = String(row["name"]);
          const sql = String(row["sql"]);
          const info = await this.db.query(`PRAGMA index_info(${q(name)})`);
          const cols = info
            .map((c) => c["name"])
            .filter((c): c is string => typeof c === "string");
          savedIndexes.push({ name, sql, columns: cols });
        }

        const changes = new Map<string, ColumnSpec>();
        const additions: ColumnSpec[] = [];
        for (const col of bp.columns) {
          if (col.isChange) {
            changes.set(col.name.toLowerCase(), col);
          } else {
            additions.push(col);
          }
        }

        const existingNames = new Set(existing.map((r) => String(r["name"]).toLowerCase()));
        for (const [lowerName, col] of changes.entries()) {
          if (!existingNames.has(lowerName)) {
            throw new Error(`Column "${col.name}" does not exist on table "${tableName}".`);
          }
        }

        const drops = new Set(bp.dropColumns.map((c) => c.toLowerCase()));
        const renames = new Map<string, string>();
        for (const r of bp.renameColumns) {
          renames.set(r.from.toLowerCase(), r.to);
        }
        const dropIndexes = new Set(bp.dropIndexes);

        const pkRows = existing
          .filter((r) => Number(r["pk"] ?? 0) > 0)
          .sort((a, b) => Number(a["pk"]) - Number(b["pk"]));
        const isCompositePk = pkRows.length > 1;

        const colDefs: string[] = [];
        const insertCols: string[] = [];
        const selectCols: string[] = [];
        const survivingCols = new Set<string>();

        for (const row of existing) {
          const origName = String(row["name"]);
          const lowerOrig = origName.toLowerCase();
          const hidden = Number(row["hidden"] ?? 0);
          if (hidden === 2 || hidden === 3) {
            // Generated columns are not directly copyable via INSERT
            continue;
          }
          if (drops.has(lowerOrig)) {
            continue;
          }

          const targetName = renames.get(lowerOrig) ?? origName;
          const changed = changes.get(lowerOrig) ?? changes.get(targetName.toLowerCase());
          insertCols.push(q(targetName));
          selectCols.push(q(origName));
          survivingCols.add(targetName.toLowerCase());

          if (changed) {
            colDefs.push(
              bp.compileColumn(targetName !== changed.name ? { ...changed, name: targetName } : changed),
            );
          } else {
            const colType = String(row["type"] ?? "TEXT") || "TEXT";
            const notNull = Number(row["not_null"] ?? 0) !== 0;
            const pk = Number(row["pk"] ?? 0);
            const dflt = row["dflt_value"];
            if (!isCompositePk && pk === 1) {
              if (colType.toUpperCase() === "INTEGER" && hasAutoincrement) {
                colDefs.push(`${q(targetName)} INTEGER PRIMARY KEY AUTOINCREMENT`);
              } else {
                colDefs.push(`${q(targetName)} ${colType} PRIMARY KEY`);
              }
            } else {
              const parts = [q(targetName), colType, notNull ? "NOT NULL" : "NULL"];
              if (singleUniqueCols.has(lowerOrig)) {
                parts.push("UNIQUE");
              }
              if (dflt !== null && dflt !== undefined) {
                parts.push(`DEFAULT ${String(dflt)}`);
              }
              colDefs.push(parts.join(" "));
            }
          }
        }

        if (isCompositePk) {
          const pkNames = pkRows
            .map((r) => String(r["name"]))
            .filter((n) => !drops.has(n.toLowerCase()))
            .map((n) => q(renames.get(n.toLowerCase()) ?? n));
          if (pkNames.length > 0) {
            colDefs.push(`PRIMARY KEY (${pkNames.join(", ")})`);
          }
        }

        for (const add of additions) {
          colDefs.push(bp.compileColumn(add));
          survivingCols.add(add.name.toLowerCase());
        }

        const tmpName = `__tarva_rebuild_${tableName}`;
        await this.db.execute(`CREATE TABLE ${q(tmpName)} (${colDefs.join(", ")})`);
        if (insertCols.length > 0) {
          await this.db.execute(
            `INSERT INTO ${q(tmpName)} (${insertCols.join(", ")}) SELECT ${selectCols.join(", ")} FROM ${q(tableName)}`,
          );
        }
        await this.db.execute(`DROP TABLE ${q(tableName)}`);
        await this.db.execute(`ALTER TABLE ${q(tmpName)} RENAME TO ${q(tableName)}`);

        const recreatedIndexNames = new Set<string>();
        for (const idx of savedIndexes) {
          if (dropIndexes.has(idx.name)) continue;
          const allSurvived = idx.columns.every(
            (c) => !drops.has(c.toLowerCase()) && survivingCols.has(c.toLowerCase()),
          );
          if (!allSurvived) continue;
          await this.db.execute(idx.sql);
          recreatedIndexNames.add(idx.name);
        }

        for (const c of bp.columns) {
          if (c.isIndexed) {
            const idxName = `idx_${tableName}_${c.name}`;
            if (!recreatedIndexNames.has(idxName)) {
              await this.db.execute(
                `CREATE INDEX ${q(idxName)} ON ${q(tableName)} (${q(c.name)})`,
              );
              recreatedIndexNames.add(idxName);
            }
          }
        }
        for (const idx of bp.indexes) {
          if (!recreatedIndexNames.has(idx.name)) {
            const cols = idx.columns.map((c) => q(c)).join(", ");
            await this.db.execute(
              `CREATE ${idx.unique ? "UNIQUE " : ""}INDEX ${q(idx.name)} ON ${q(tableName)} (${cols})`,
            );
            recreatedIndexNames.add(idx.name);
          }
        }
      });
    } finally {
      if (canToggleFk && fkWasOn) {
        await this.db.execute("PRAGMA foreign_keys = ON");
      }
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

  /** Whether the table has the column; names compare without regard to case. */
  async hasColumn(tableName: string, column: string): Promise<boolean> {
    const sql = {
      sqlite: "SELECT name AS name FROM pragma_table_info(?)",
      postgres:
        "SELECT column_name AS name FROM information_schema.columns WHERE table_schema = current_schema() AND table_name = ?",
      mysql:
        "SELECT column_name AS name FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = ?",
    }[this.db.dialect];
    const rows = await this.db.query(sql, [tableName]);
    return rows.some((row) => String(row["name"]).toLowerCase() === column.toLowerCase());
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
          applied_at: activeClock.now(),
        });
      });
      ran.push(m.id);
    }
    return ran;
  }
}
