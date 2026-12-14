import { Current, HttpException } from "@seroni/core";
import { DB, type Database } from "./database.js";
import type { SqlRow, SqlValue } from "./driver.js";
import { OptimisticLockException } from "./optimistic-lock.js";
import type { QueryBuilder } from "./query-builder.js";

export type RelationSpec =
  | {
      readonly kind: "belongsTo";
      readonly target: () => ModelRepository<SqlRow>;
      readonly foreignKey: string;
      readonly ownerKey?: string;
    }
  | {
      readonly kind: "hasMany";
      readonly target: () => ModelRepository<SqlRow>;
      readonly foreignKey: string;
      readonly localKey?: string;
    }
  | {
      readonly kind: "hasOne";
      readonly target: () => ModelRepository<SqlRow>;
      readonly foreignKey: string;
      readonly localKey?: string;
    };

export interface ModelConfig<T extends SqlRow> {
  readonly table: string;
  readonly primaryKey?: keyof T & string;
  /** Column name for automated optimistic locking (e.g. `"version"`). */
  readonly versionColumn?: keyof T & string;
  /** Enables soft deletes via the given column (default `"deleted_at"` when `true`). */
  readonly softDeletes?: boolean | (keyof T & string);
  /** Manages `created_at` and `updated_at` ISO timestamps automatically. */
  readonly timestamps?: boolean;
  /** Optional row hydrator to coerce dialect types (e.g. SQLite 0/1 -> boolean). */
  readonly hydrate?: (row: SqlRow) => T;
  readonly relations?: Record<string, RelationSpec>;
}

export interface ModelRepository<T extends SqlRow> {
  readonly table: string;
  readonly primaryKey: string;
  readonly versionColumn: string | undefined;
  readonly softDeleteColumn: string | undefined;
  query(db?: Database): QueryBuilder<T>;
  withTrashed(db?: Database): QueryBuilder<T>;
  onlyTrashed(db?: Database): QueryBuilder<T>;
  all(db?: Database): Promise<readonly T[]>;
  find(id: SqlValue, db?: Database): Promise<T | undefined>;
  findOrFail(id: SqlValue, db?: Database): Promise<T>;
  create(attributes: Partial<T>, db?: Database): Promise<T>;
  update(record: T, patch: Partial<T>, db?: Database): Promise<T>;
  /**
   * Re-fetches and retries `mutator` automatically when `OptimisticLockException`
   * occurs under concurrent writes.
   */
  updateWithRetry(
    id: SqlValue,
    mutator: (current: T) => Partial<T> | Promise<Partial<T>>,
    maxAttempts?: number,
    db?: Database,
  ): Promise<T>;
  delete(recordOrId: T | SqlValue, db?: Database): Promise<boolean>;
  forceDelete(recordOrId: T | SqlValue, db?: Database): Promise<boolean>;
  restore(id: SqlValue, db?: Database): Promise<boolean>;
  /** Batch-loads named relations onto a list of records in 1 query per relation (zero N+1). */
  load<R extends T = T>(
    records: readonly R[],
    relationNames: readonly string[],
    db?: Database,
  ): Promise<readonly (R & Record<string, unknown>)[]>;
}

export function defineModel<T extends SqlRow>(config: ModelConfig<T>): ModelRepository<T> {
  const pk = config.primaryKey ?? "id";
  const versionCol = config.versionColumn;
  const softDelCol =
    config.softDeletes === true
      ? "deleted_at"
      : typeof config.softDeletes === "string"
        ? config.softDeletes
        : undefined;
  const timestamps = config.timestamps ?? false;
  const hydrate = config.hydrate ?? ((r: SqlRow) => ({ ...r }) as T);
  const relations = config.relations ?? {};

  const resolveDb = (db?: Database): Database => db ?? DB.current();
  const nowIso = (): string =>
    (Current.hasApp() ? Current.app().clock.now() : new Date()).toISOString();

  const repo: ModelRepository<T> = {
    table: config.table,
    primaryKey: pk,
    versionColumn: versionCol,
    softDeleteColumn: softDelCol,

    query(db?: Database): QueryBuilder<T> {
      const q = resolveDb(db).table<T>(config.table);
      if (softDelCol) q.whereNull(softDelCol);
      return q;
    },

    withTrashed(db?: Database): QueryBuilder<T> {
      return resolveDb(db).table<T>(config.table);
    },

    onlyTrashed(db?: Database): QueryBuilder<T> {
      const q = resolveDb(db).table<T>(config.table);
      if (softDelCol) q.whereNotNull(softDelCol);
      return q;
    },

    async all(db?: Database): Promise<readonly T[]> {
      const rows = await repo.query(db).get();
      return rows.map(hydrate);
    },

    async find(id: SqlValue, db?: Database): Promise<T | undefined> {
      const row = await repo.query(db).where(pk, id).first();
      return row ? hydrate(row) : undefined;
    },

    async findOrFail(id: SqlValue, db?: Database): Promise<T> {
      const row = await repo.find(id, db);
      if (!row) {
        throw HttpException.notFound(`${config.table} (${String(id)}) not found.`);
      }
      return row;
    },

    async create(attributes: Partial<T>, db?: Database): Promise<T> {
      const database = resolveDb(db);
      const payload: Record<string, SqlValue> = {};
      for (const [k, v] of Object.entries(attributes)) {
        if (v !== undefined) payload[k] = v as SqlValue;
      }
      if (versionCol && payload[versionCol] === undefined) {
        payload[versionCol] = 1;
      }
      if (timestamps) {
        const now = nowIso();
        if (payload["created_at"] === undefined) payload["created_at"] = now;
        if (payload["updated_at"] === undefined) payload["updated_at"] = now;
      }

      const id =
        payload[pk] !== undefined
          ? (await database.table(config.table).insert(payload), payload[pk] as number | string)
          : await database.table(config.table).insertGetId(payload, pk);

      const created = await database.table<T>(config.table).where(pk, id).first();
      if (!created) {
        throw new Error(`Failed to reload newly created row from "${config.table}".`);
      }
      return hydrate(created);
    },

    async update(record: T, patch: Partial<T>, db?: Database): Promise<T> {
      const database = resolveDb(db);
      const id = record[pk] as SqlValue;
      if (id === undefined || id === null) {
        throw new Error(`Cannot update "${config.table}" without primary key "${pk}".`);
      }

      const values: Record<string, SqlValue> = {};
      for (const [k, v] of Object.entries(patch)) {
        if (k === pk || k === versionCol) continue;
        if (v !== undefined) values[k] = v as SqlValue;
      }
      if (timestamps) {
        values["updated_at"] = nowIso();
      }

      const q = database.table(config.table).where(pk, id);
      if (softDelCol) q.whereNull(softDelCol);

      let expectedVersion: number | undefined;
      if (versionCol) {
        expectedVersion = Number(record[versionCol]);
        if (!Number.isFinite(expectedVersion)) {
          throw new Error(
            `Model "${config.table}" requires numeric version column "${versionCol}" for update.`,
          );
        }
        values[versionCol] = expectedVersion + 1;
        q.where(versionCol, expectedVersion);
      }

      const affected = await q.update(values);
      if (affected === 0) {
        if (versionCol && expectedVersion !== undefined) {
          throw new OptimisticLockException(config.table, id, expectedVersion);
        }
        throw HttpException.notFound(`${config.table} (${String(id)}) not found.`);
      }

      const updated = await database.table<T>(config.table).where(pk, id).first();
      if (!updated) {
        throw new Error(`Failed to reload updated row from "${config.table}".`);
      }
      return hydrate(updated);
    },

    async updateWithRetry(
      id: SqlValue,
      mutator: (current: T) => Partial<T> | Promise<Partial<T>>,
      maxAttempts = 3,
      db?: Database,
    ): Promise<T> {
      const attempts = Math.max(1, maxAttempts);
      let lastError: unknown;
      for (let attempt = 1; attempt <= attempts; attempt++) {
        const current = await repo.findOrFail(id, db);
        const patch = await mutator(current);
        try {
          return await repo.update(current, patch, db);
        } catch (err) {
          if (err instanceof OptimisticLockException && attempt < attempts) {
            lastError = err;
            continue;
          }
          throw err;
        }
      }
      throw lastError;
    },

    async delete(recordOrId: T | SqlValue, db?: Database): Promise<boolean> {
      const database = resolveDb(db);
      const id =
        typeof recordOrId === "object" && recordOrId !== null && !(recordOrId instanceof Uint8Array) && !(recordOrId instanceof Date)
          ? (recordOrId[pk] as SqlValue)
          : (recordOrId as SqlValue);

      if (softDelCol) {
        const patch: Record<string, SqlValue> = { [softDelCol]: nowIso() };
        if (timestamps) patch["updated_at"] = nowIso();
        const affected = await database
          .table(config.table)
          .where(pk, id)
          .whereNull(softDelCol)
          .update(patch);
        return affected > 0;
      }
      const affected = await database.table(config.table).where(pk, id).delete();
      return affected > 0;
    },

    async forceDelete(recordOrId: T | SqlValue, db?: Database): Promise<boolean> {
      const database = resolveDb(db);
      const id =
        typeof recordOrId === "object" && recordOrId !== null && !(recordOrId instanceof Uint8Array) && !(recordOrId instanceof Date)
          ? (recordOrId[pk] as SqlValue)
          : (recordOrId as SqlValue);
      const affected = await database.table(config.table).where(pk, id).delete();
      return affected > 0;
    },

    async restore(id: SqlValue, db?: Database): Promise<boolean> {
      if (!softDelCol) return false;
      const database = resolveDb(db);
      const patch: Record<string, SqlValue> = { [softDelCol]: null };
      if (timestamps) patch["updated_at"] = nowIso();
      const affected = await database
        .table(config.table)
        .where(pk, id)
        .whereNotNull(softDelCol)
        .update(patch);
      return affected > 0;
    },

    async load<R extends T = T>(
      records: readonly R[],
      relationNames: readonly string[],
      db?: Database,
    ): Promise<readonly (R & Record<string, unknown>)[]> {
      if (records.length === 0 || relationNames.length === 0) {
        return records.map((r) => ({ ...r })) as readonly (R & Record<string, unknown>)[];
      }
      const database = resolveDb(db);
      const out = records.map((r) => ({ ...r })) as Array<R & Record<string, unknown>>;

      for (const name of relationNames) {
        const spec = relations[name];
        if (!spec) {
          throw new Error(`Relation "${name}" is not defined on model "${config.table}".`);
        }
        const targetRepo = spec.target();

        if (spec.kind === "belongsTo") {
          const ownerKey = spec.ownerKey ?? targetRepo.primaryKey;
          const fkValues = Array.from(
            new Set(
              out
                .map((r) => r[spec.foreignKey] as SqlValue)
                .filter((v): v is Exclude<SqlValue, null> => v !== null && v !== undefined),
            ),
          );
          const related =
            fkValues.length === 0
              ? []
              : await targetRepo.query(database).whereIn(ownerKey, fkValues).get();
          const byKey = new Map<string, SqlRow>();
          for (const row of related) {
            byKey.set(String(row[ownerKey]), row);
          }
          for (const rec of out) {
            const fk = rec[spec.foreignKey];
            (rec as Record<string, unknown>)[name] =
              fk === null || fk === undefined ? null : (byKey.get(String(fk)) ?? null);
          }
        } else {
          const localKey = spec.localKey ?? pk;
          const localValues = Array.from(
            new Set(
              out
                .map((r) => r[localKey] as SqlValue)
                .filter((v): v is Exclude<SqlValue, null> => v !== null && v !== undefined),
            ),
          );
          const related =
            localValues.length === 0
              ? []
              : await targetRepo.query(database).whereIn(spec.foreignKey, localValues).get();
          const grouped = new Map<string, SqlRow[]>();
          for (const row of related) {
            const key = String(row[spec.foreignKey]);
            let list = grouped.get(key);
            if (!list) {
              list = [];
              grouped.set(key, list);
            }
            list.push(row);
          }
          for (const rec of out) {
            const lk = rec[localKey];
            const list = lk === null || lk === undefined ? [] : (grouped.get(String(lk)) ?? []);
            (rec as Record<string, unknown>)[name] = spec.kind === "hasOne" ? (list[0] ?? null) : list;
          }
        }
      }
      return out;
    },
  };

  return repo;
}

export class ModelFactory<T extends SqlRow> {
  private seq = 0;

  constructor(
    private readonly repo: ModelRepository<T>,
    private readonly definition: (seq: number) => Partial<T>,
    private readonly overrides: readonly ((seq: number) => Partial<T>)[] = [],
    private readonly batchCount = 1,
  ) {}

  state(patch: Partial<T> | ((seq: number) => Partial<T>)): ModelFactory<T> {
    const fn = typeof patch === "function" ? patch : () => patch;
    return new ModelFactory(this.repo, this.definition, [...this.overrides, fn], this.batchCount);
  }

  count(n: number): ModelFactory<T> {
    return new ModelFactory(this.repo, this.definition, this.overrides, Math.max(1, n));
  }

  make(extra: Partial<T> = {}): Partial<T> {
    const seq = ++this.seq;
    let out: Partial<T> = { ...this.definition(seq) };
    for (const ov of this.overrides) {
      out = { ...out, ...ov(seq) };
    }
    return { ...out, ...extra };
  }

  async create(extra: Partial<T> = {}, db?: Database): Promise<T> {
    return this.repo.create(this.make(extra), db);
  }

  async createMany(extra: Partial<T> = {}, db?: Database): Promise<readonly T[]> {
    const created: T[] = [];
    for (let i = 0; i < this.batchCount; i++) {
      created.push(await this.create(extra, db));
    }
    return created;
  }
}

export function defineFactory<T extends SqlRow>(
  repo: ModelRepository<T>,
  definition: (seq: number) => Partial<T>,
): ModelFactory<T> {
  return new ModelFactory(repo, definition);
}
