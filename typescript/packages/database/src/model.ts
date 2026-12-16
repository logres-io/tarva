import { AsyncLocalStorage } from "node:async_hooks";
import { Current, HttpException } from "@tarva/core";
import { DB, type Database } from "./database.js";
import { quoteIdent, type SqlDialect, type SqlRow, type SqlValue } from "./driver.js";
import { OptimisticLockException } from "./optimistic-lock.js";
import type { QueryBuilder } from "./query-builder.js";

const SUPPRESS_EVENTS = new AsyncLocalStorage<boolean>();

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
    }
  | {
      readonly kind: "belongsToMany";
      readonly target: () => ModelRepository<SqlRow>;
      readonly pivotTable: string;
      readonly foreignPivotKey: string;
      readonly relatedPivotKey: string;
      readonly localKey?: string;
      readonly relatedKey?: string;
      readonly pivotColumns?: readonly string[];
    }
  | {
      readonly kind: "hasManyThrough" | "hasOneThrough";
      readonly target: () => ModelRepository<SqlRow>;
      readonly throughTable: string;
      readonly firstKey: string;
      readonly secondKey: string;
      readonly localKey?: string;
      readonly secondLocalKey?: string;
    }
  | {
      readonly kind: "morphMany" | "morphOne";
      readonly target: () => ModelRepository<SqlRow>;
      readonly morphTypeColumn: string;
      readonly morphIdColumn: string;
      readonly morphTypeValue: string;
      readonly localKey?: string;
    }
  | {
      readonly kind: "morphTo";
      readonly morphTypeColumn: string;
      readonly morphIdColumn: string;
      readonly morphMap: Record<string, () => ModelRepository<SqlRow>>;
    };

export interface ModelHooks<T extends SqlRow> {
  creating?(attributes: Record<string, SqlValue>): void | Promise<void>;
  created?(record: T): void | Promise<void>;
  updating?(record: T, patch: Record<string, SqlValue>): void | Promise<void>;
  updated?(record: T): void | Promise<void>;
  deleting?(recordOrId: T | SqlValue): void | Promise<void>;
  deleted?(id: SqlValue): void | Promise<void>;
}

export interface AggregateSpec {
  readonly relation: string;
  readonly fn: "count" | "sum" | "avg" | "min" | "max" | "exists";
  readonly column?: string;
  readonly as?: string;
}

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
  readonly hooks?: ModelHooks<T>;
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
  createMany(rows: readonly Partial<T>[], db?: Database): Promise<readonly T[]>;
  upsert(
    attributes: Partial<T>,
    conflictColumns: readonly string[],
    updateColumns?: readonly string[],
    db?: Database,
  ): Promise<void>;
  replicate(record: T, overrides?: Partial<T>, db?: Database): Promise<T>;
  update(record: T, patch: Partial<T>, db?: Database): Promise<T>;
  updateWithRetry(
    id: SqlValue,
    mutator: (current: T) => Partial<T> | Promise<Partial<T>>,
    maxAttempts?: number,
    db?: Database,
  ): Promise<T>;
  delete(recordOrId: T | SqlValue, db?: Database): Promise<boolean>;
  forceDelete(recordOrId: T | SqlValue, db?: Database): Promise<boolean>;
  restore(id: SqlValue, db?: Database): Promise<boolean>;
  /** Executes `fn` with model lifecycle hooks suppressed for the current async scope. */
  withoutEvents<R>(fn: () => R | Promise<R>): Promise<R>;
  /** Batch-loads named relations onto a list of records in 1 query per relation (zero N+1). */
  load<R extends T = T>(
    records: readonly R[],
    relationNames: readonly string[],
    db?: Database,
  ): Promise<readonly (R & Record<string, unknown>)[]>;
  /** Computes related counts/sums/avgs/mins/maxes/exists onto a list of records. */
  loadAggregates<R extends T = T>(
    records: readonly R[],
    specs: readonly AggregateSpec[],
    db?: Database,
  ): Promise<readonly (R & Record<string, unknown>)[]>;
  /** Attaches related IDs on a `belongsToMany` pivot table (with optional extra pivot data). */
  attach(
    relationName: string,
    parentId: SqlValue,
    relatedIds: readonly SqlValue[],
    pivotData?: Record<string, SqlValue>,
    db?: Database,
  ): Promise<void>;
  /** Detaches related IDs (or all if omitted) from a `belongsToMany` pivot table. */
  detach(
    relationName: string,
    parentId: SqlValue,
    relatedIds?: readonly SqlValue[],
    db?: Database,
  ): Promise<number>;
  /** Replaces all attached IDs on a `belongsToMany` pivot table atomically. */
  sync(
    relationName: string,
    parentId: SqlValue,
    relatedIds: readonly SqlValue[],
    pivotData?: Record<string, SqlValue>,
    db?: Database,
  ): Promise<void>;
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
  const hooks = config.hooks;

  const resolveDb = (db?: Database): Database => db ?? DB.current();
  const nowIso = (): string =>
    (Current.hasApp() ? Current.app().clock.now() : new Date()).toISOString();
  const eventsEnabled = (): boolean => !SUPPRESS_EVENTS.getStore();

  const requirePivotRelation = (relationName: string) => {
    const spec = relations[relationName];
    if (!spec || spec.kind !== "belongsToMany") {
      throw new Error(`Relation "${relationName}" on "${config.table}" is not a belongsToMany relation.`);
    }
    return spec;
  };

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

      if (eventsEnabled() && hooks?.creating) {
        await hooks.creating(payload);
      }

      const id =
        payload[pk] !== undefined
          ? (await database.table(config.table).insert(payload), payload[pk] as number | string)
          : await database.table(config.table).insertGetId(payload, pk);

      const created = await database.table<T>(config.table).where(pk, id).first();
      if (!created) {
        throw new Error(`Failed to reload newly created row from "${config.table}".`);
      }
      const hydrated = hydrate(created);
      if (eventsEnabled() && hooks?.created) {
        await hooks.created(hydrated);
      }
      return hydrated;
    },

    async createMany(rows: readonly Partial<T>[], db?: Database): Promise<readonly T[]> {
      const out: T[] = [];
      for (const row of rows) {
        out.push(await repo.create(row, db));
      }
      return out;
    },

    async upsert(
      attributes: Partial<T>,
      conflictColumns: readonly string[],
      updateColumns?: readonly string[],
      db?: Database,
    ): Promise<void> {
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
        payload["updated_at"] = now;
      }
      await database.table(config.table).upsert(payload, conflictColumns, updateColumns);
    },

    async replicate(record: T, overrides: Partial<T> = {}, db?: Database): Promise<T> {
      const copy: Record<string, unknown> = { ...record, ...overrides };
      delete copy[pk];
      if (versionCol) delete copy[versionCol];
      if (timestamps) {
        delete copy["created_at"];
        delete copy["updated_at"];
      }
      if (softDelCol) delete copy[softDelCol];
      return repo.create(copy as Partial<T>, db);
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
      if (eventsEnabled() && hooks?.updating) {
        await hooks.updating(record, values);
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
      const hydrated = hydrate(updated);
      if (eventsEnabled() && hooks?.updated) {
        await hooks.updated(hydrated);
      }
      return hydrated;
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
        typeof recordOrId === "object" &&
        recordOrId !== null &&
        !(recordOrId instanceof Uint8Array) &&
        !(recordOrId instanceof Date)
          ? (recordOrId[pk] as SqlValue)
          : (recordOrId as SqlValue);

      if (eventsEnabled() && hooks?.deleting) {
        await hooks.deleting(recordOrId);
      }

      let affected: number;
      if (softDelCol) {
        const patch: Record<string, SqlValue> = { [softDelCol]: nowIso() };
        if (timestamps) patch["updated_at"] = nowIso();
        affected = await database
          .table(config.table)
          .where(pk, id)
          .whereNull(softDelCol)
          .update(patch);
      } else {
        affected = await database.table(config.table).where(pk, id).delete();
      }

      if (affected > 0 && eventsEnabled() && hooks?.deleted) {
        await hooks.deleted(id);
      }
      return affected > 0;
    },

    async forceDelete(recordOrId: T | SqlValue, db?: Database): Promise<boolean> {
      const database = resolveDb(db);
      const id =
        typeof recordOrId === "object" &&
        recordOrId !== null &&
        !(recordOrId instanceof Uint8Array) &&
        !(recordOrId instanceof Date)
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

    async withoutEvents<R>(fn: () => R | Promise<R>): Promise<R> {
      return SUPPRESS_EVENTS.run(true, fn);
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

        if (spec.kind === "belongsTo") {
          const targetRepo = spec.target();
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
        } else if (spec.kind === "hasMany" || spec.kind === "hasOne") {
          const targetRepo = spec.target();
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
        } else if (spec.kind === "belongsToMany") {
          const targetRepo = spec.target();
          const localKey = spec.localKey ?? pk;
          const relatedKey = spec.relatedKey ?? targetRepo.primaryKey;
          const localValues = Array.from(
            new Set(
              out
                .map((r) => r[localKey] as SqlValue)
                .filter((v): v is Exclude<SqlValue, null> => v !== null && v !== undefined),
            ),
          );
          const pivots =
            localValues.length === 0
              ? []
              : await database
                  .table(spec.pivotTable)
                  .whereIn(spec.foreignPivotKey, localValues)
                  .get();
          const relatedIds = Array.from(
            new Set(
              pivots
                .map((p) => p[spec.relatedPivotKey] as SqlValue)
                .filter((v): v is Exclude<SqlValue, null> => v !== null && v !== undefined),
            ),
          );
          const relatedRows =
            relatedIds.length === 0
              ? []
              : await targetRepo.query(database).whereIn(relatedKey, relatedIds).get();
          const relatedById = new Map<string, SqlRow>();
          for (const row of relatedRows) {
            relatedById.set(String(row[relatedKey]), row);
          }
          const grouped = new Map<string, SqlRow[]>();
          for (const pivot of pivots) {
            const parentK = String(pivot[spec.foreignPivotKey]);
            const rel = relatedById.get(String(pivot[spec.relatedPivotKey]));
            if (!rel) continue;
            let entry: SqlRow = rel;
            if (spec.pivotColumns && spec.pivotColumns.length > 0) {
              const pivotObj: Record<string, SqlValue> = {};
              for (const col of spec.pivotColumns) {
                pivotObj[col] = (pivot[col] ?? null) as SqlValue;
              }
              entry = { ...rel, pivot: pivotObj as unknown as SqlValue };
            }
            let list = grouped.get(parentK);
            if (!list) {
              list = [];
              grouped.set(parentK, list);
            }
            list.push(entry);
          }
          for (const rec of out) {
            const lk = rec[localKey];
            (rec as Record<string, unknown>)[name] =
              lk === null || lk === undefined ? [] : (grouped.get(String(lk)) ?? []);
          }
        } else if (spec.kind === "hasManyThrough" || spec.kind === "hasOneThrough") {
          const targetRepo = spec.target();
          const localKey = spec.localKey ?? pk;
          const secondLocalKey = spec.secondLocalKey ?? "id";
          const localValues = Array.from(
            new Set(
              out
                .map((r) => r[localKey] as SqlValue)
                .filter((v): v is Exclude<SqlValue, null> => v !== null && v !== undefined),
            ),
          );
          const throughRows =
            localValues.length === 0
              ? []
              : await database.table(spec.throughTable).whereIn(spec.firstKey, localValues).get();
          const throughIds = Array.from(
            new Set(
              throughRows
                .map((t) => t[secondLocalKey] as SqlValue)
                .filter((v): v is Exclude<SqlValue, null> => v !== null && v !== undefined),
            ),
          );
          const targetRows =
            throughIds.length === 0
              ? []
              : await targetRepo.query(database).whereIn(spec.secondKey, throughIds).get();
          const parentByThrough = new Map<string, string>();
          for (const t of throughRows) {
            parentByThrough.set(String(t[secondLocalKey]), String(t[spec.firstKey]));
          }
          const grouped = new Map<string, SqlRow[]>();
          for (const row of targetRows) {
            const parentK = parentByThrough.get(String(row[spec.secondKey]));
            if (!parentK) continue;
            let list = grouped.get(parentK);
            if (!list) {
              list = [];
              grouped.set(parentK, list);
            }
            list.push(row);
          }
          for (const rec of out) {
            const lk = rec[localKey];
            const list = lk === null || lk === undefined ? [] : (grouped.get(String(lk)) ?? []);
            (rec as Record<string, unknown>)[name] =
              spec.kind === "hasOneThrough" ? (list[0] ?? null) : list;
          }
        } else if (spec.kind === "morphMany" || spec.kind === "morphOne") {
          const targetRepo = spec.target();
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
              : await targetRepo
                  .query(database)
                  .where(spec.morphTypeColumn, spec.morphTypeValue)
                  .whereIn(spec.morphIdColumn, localValues)
                  .get();
          const grouped = new Map<string, SqlRow[]>();
          for (const row of related) {
            const key = String(row[spec.morphIdColumn]);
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
            (rec as Record<string, unknown>)[name] = spec.kind === "morphOne" ? (list[0] ?? null) : list;
          }
        } else if (spec.kind === "morphTo") {
          const idsByType = new Map<string, Set<SqlValue>>();
          for (const rec of out) {
            const t = rec[spec.morphTypeColumn];
            const id = rec[spec.morphIdColumn] as SqlValue;
            if (typeof t !== "string" || id === null || id === undefined) continue;
            let set = idsByType.get(t);
            if (!set) {
              set = new Set();
              idsByType.set(t, set);
            }
            set.add(id);
          }
          const loaded = new Map<string, SqlRow>();
          for (const [morphType, ids] of idsByType.entries()) {
            const factory = spec.morphMap[morphType];
            if (!factory || ids.size === 0) continue;
            const targetRepo = factory();
            const rows = await targetRepo
              .query(database)
              .whereIn(targetRepo.primaryKey, Array.from(ids))
              .get();
            for (const row of rows) {
              loaded.set(`${morphType}:${String(row[targetRepo.primaryKey])}`, row);
            }
          }
          for (const rec of out) {
            const t = rec[spec.morphTypeColumn];
            const id = rec[spec.morphIdColumn];
            (rec as Record<string, unknown>)[name] =
              typeof t === "string" && id !== null && id !== undefined
                ? (loaded.get(`${t}:${String(id)}`) ?? null)
                : null;
          }
        }
      }
      return out;
    },

    async loadAggregates<R extends T = T>(
      records: readonly R[],
      specs: readonly AggregateSpec[],
      db?: Database,
    ): Promise<readonly (R & Record<string, unknown>)[]> {
      if (records.length === 0 || specs.length === 0) {
        return records.map((r) => ({ ...r })) as readonly (R & Record<string, unknown>)[];
      }
      const database = resolveDb(db);
      const dialect: SqlDialect = database.dialect;
      const q = (ident: string): string => quoteIdent(dialect, ident);
      const out = records.map((r) => ({ ...r })) as Array<R & Record<string, unknown>>;

      const specsByRelation = new Map<string, AggregateSpec[]>();
      for (const spec of specs) {
        let list = specsByRelation.get(spec.relation);
        if (!list) {
          list = [];
          specsByRelation.set(spec.relation, list);
        }
        list.push(spec);
      }

      const defaultAggValue = (spec: AggregateSpec): number | boolean | null => {
        if (spec.fn === "count") return 0;
        if (spec.fn === "exists") return false;
        if (spec.fn === "sum") return 0;
        return null;
      };

      const aliasFor = (spec: AggregateSpec): string =>
        spec.as ??
        (spec.fn === "count"
          ? `${spec.relation}_count`
          : spec.fn === "exists"
            ? `${spec.relation}_exists`
            : `${spec.relation}_${spec.fn}_${spec.column ?? "id"}`);

      const buildAggSelects = (
        relSpecs: readonly AggregateSpec[],
        tablePrefix?: string,
        fallbackCol = "id",
      ): string =>
        relSpecs
          .map((spec, idx) => {
            const alias = q(`__agg_${idx}`);
            if (spec.fn === "count" || spec.fn === "exists") {
              return `COUNT(*) AS ${alias}`;
            }
            const rawCol = spec.column ?? fallbackCol;
            const colExpr = tablePrefix ? q(`${tablePrefix}.${rawCol}`) : q(rawCol);
            const sqlFn = spec.fn.toUpperCase();
            return `${sqlFn}(${colExpr}) AS ${alias}`;
          })
          .join(", ");

      const coerceAggRowValue = (spec: AggregateSpec, raw: unknown): number | boolean | null => {
        if (spec.fn === "count") return raw === null || raw === undefined ? 0 : Number(raw);
        if (spec.fn === "exists") return Number(raw ?? 0) > 0;
        if (spec.fn === "sum") return raw === null || raw === undefined ? 0 : Number(raw);
        return raw === null || raw === undefined ? null : Number(raw);
      };

      const applyAggMap = (
        relSpecs: readonly AggregateSpec[],
        keyOf: (rec: R & Record<string, unknown>) => string | undefined,
        rowsByKey: Map<string, SqlRow>,
      ): void => {
        for (const rec of out) {
          const k = keyOf(rec);
          const aggRow = k !== undefined ? rowsByKey.get(k) : undefined;
          for (let i = 0; i < relSpecs.length; i++) {
            const spec = relSpecs[i]!;
            const alias = aliasFor(spec);
            (rec as Record<string, unknown>)[alias] = aggRow
              ? coerceAggRowValue(spec, aggRow[`__agg_${i}`])
              : defaultAggValue(spec);
          }
        }
      };

      for (const [relName, relSpecs] of specsByRelation.entries()) {
        const rel = relations[relName];
        if (!rel) {
          throw new Error(`Relation "${relName}" is not defined on model "${config.table}".`);
        }

        if (rel.kind === "hasMany" || rel.kind === "hasOne") {
          const targetRepo = rel.target();
          const localKey = rel.localKey ?? pk;
          const localValues = Array.from(
            new Set(
              out
                .map((r) => r[localKey] as SqlValue)
                .filter((v): v is Exclude<SqlValue, null> => v !== null && v !== undefined),
            ),
          );
          const byKey = new Map<string, SqlRow>();
          if (localValues.length > 0) {
            const placeholders = localValues.map(() => "?").join(", ");
            const fkCol = q(rel.foreignKey);
            const aggs = buildAggSelects(relSpecs, undefined, targetRepo.primaryKey);
            const softFilter = targetRepo.softDeleteColumn
              ? ` AND ${q(targetRepo.softDeleteColumn)} IS NULL`
              : "";
            const sql = `SELECT ${fkCol} AS ${q("__tarva_gk")}, ${aggs} FROM ${q(targetRepo.table)} WHERE ${fkCol} IN (${placeholders})${softFilter} GROUP BY ${fkCol}`;
            const rows = await database.query(sql, localValues);
            for (const row of rows) {
              byKey.set(String(row["__tarva_gk"]), row);
            }
          }
          applyAggMap(
            relSpecs,
            (rec) => {
              const v = rec[localKey];
              return v === null || v === undefined ? undefined : String(v);
            },
            byKey,
          );
        } else if (rel.kind === "belongsTo") {
          const targetRepo = rel.target();
          const ownerKey = rel.ownerKey ?? targetRepo.primaryKey;
          const fkValues = Array.from(
            new Set(
              out
                .map((r) => r[rel.foreignKey] as SqlValue)
                .filter((v): v is Exclude<SqlValue, null> => v !== null && v !== undefined),
            ),
          );
          const byKey = new Map<string, SqlRow>();
          if (fkValues.length > 0) {
            const placeholders = fkValues.map(() => "?").join(", ");
            const okCol = q(ownerKey);
            const aggs = buildAggSelects(relSpecs, undefined, targetRepo.primaryKey);
            const softFilter = targetRepo.softDeleteColumn
              ? ` AND ${q(targetRepo.softDeleteColumn)} IS NULL`
              : "";
            const sql = `SELECT ${okCol} AS ${q("__tarva_gk")}, ${aggs} FROM ${q(targetRepo.table)} WHERE ${okCol} IN (${placeholders})${softFilter} GROUP BY ${okCol}`;
            const rows = await database.query(sql, fkValues);
            for (const row of rows) {
              byKey.set(String(row["__tarva_gk"]), row);
            }
          }
          applyAggMap(
            relSpecs,
            (rec) => {
              const v = rec[rel.foreignKey];
              return v === null || v === undefined ? undefined : String(v);
            },
            byKey,
          );
        } else if (rel.kind === "morphMany" || rel.kind === "morphOne") {
          const targetRepo = rel.target();
          const localKey = rel.localKey ?? pk;
          const localValues = Array.from(
            new Set(
              out
                .map((r) => r[localKey] as SqlValue)
                .filter((v): v is Exclude<SqlValue, null> => v !== null && v !== undefined),
            ),
          );
          const byKey = new Map<string, SqlRow>();
          if (localValues.length > 0) {
            const placeholders = localValues.map(() => "?").join(", ");
            const idCol = q(rel.morphIdColumn);
            const typeCol = q(rel.morphTypeColumn);
            const aggs = buildAggSelects(relSpecs, undefined, targetRepo.primaryKey);
            const softFilter = targetRepo.softDeleteColumn
              ? ` AND ${q(targetRepo.softDeleteColumn)} IS NULL`
              : "";
            const sql = `SELECT ${idCol} AS ${q("__tarva_gk")}, ${aggs} FROM ${q(targetRepo.table)} WHERE ${typeCol} = ? AND ${idCol} IN (${placeholders})${softFilter} GROUP BY ${idCol}`;
            const rows = await database.query(sql, [rel.morphTypeValue, ...localValues]);
            for (const row of rows) {
              byKey.set(String(row["__tarva_gk"]), row);
            }
          }
          applyAggMap(
            relSpecs,
            (rec) => {
              const v = rec[localKey];
              return v === null || v === undefined ? undefined : String(v);
            },
            byKey,
          );
        } else if (rel.kind === "belongsToMany") {
          const targetRepo = rel.target();
          const localKey = rel.localKey ?? pk;
          const relatedKey = rel.relatedKey ?? targetRepo.primaryKey;
          const localValues = Array.from(
            new Set(
              out
                .map((r) => r[localKey] as SqlValue)
                .filter((v): v is Exclude<SqlValue, null> => v !== null && v !== undefined),
            ),
          );
          const byKey = new Map<string, SqlRow>();
          if (localValues.length > 0) {
            const placeholders = localValues.map(() => "?").join(", ");
            const pivotFk = q(`${rel.pivotTable}.${rel.foreignPivotKey}`);
            const pivotRelKey = q(`${rel.pivotTable}.${rel.relatedPivotKey}`);
            const targetRelKey = q(`${targetRepo.table}.${relatedKey}`);
            const aggs = buildAggSelects(relSpecs, targetRepo.table, targetRepo.primaryKey);
            const softFilter = targetRepo.softDeleteColumn
              ? ` AND ${q(`${targetRepo.table}.${targetRepo.softDeleteColumn}`)} IS NULL`
              : "";
            const sql = `SELECT ${pivotFk} AS ${q("__tarva_gk")}, ${aggs} FROM ${q(targetRepo.table)} INNER JOIN ${q(rel.pivotTable)} ON ${pivotRelKey} = ${targetRelKey} WHERE ${pivotFk} IN (${placeholders})${softFilter} GROUP BY ${pivotFk}`;
            const rows = await database.query(sql, localValues);
            for (const row of rows) {
              byKey.set(String(row["__tarva_gk"]), row);
            }
          }
          applyAggMap(
            relSpecs,
            (rec) => {
              const v = rec[localKey];
              return v === null || v === undefined ? undefined : String(v);
            },
            byKey,
          );
        } else if (rel.kind === "hasManyThrough" || rel.kind === "hasOneThrough") {
          const targetRepo = rel.target();
          const localKey = rel.localKey ?? pk;
          const secondLocalKey = rel.secondLocalKey ?? "id";
          const localValues = Array.from(
            new Set(
              out
                .map((r) => r[localKey] as SqlValue)
                .filter((v): v is Exclude<SqlValue, null> => v !== null && v !== undefined),
            ),
          );
          const byKey = new Map<string, SqlRow>();
          if (localValues.length > 0) {
            const placeholders = localValues.map(() => "?").join(", ");
            const throughFirst = q(`${rel.throughTable}.${rel.firstKey}`);
            const throughSecondLocal = q(`${rel.throughTable}.${secondLocalKey}`);
            const targetSecond = q(`${targetRepo.table}.${rel.secondKey}`);
            const aggs = buildAggSelects(relSpecs, targetRepo.table, targetRepo.primaryKey);
            const softFilter = targetRepo.softDeleteColumn
              ? ` AND ${q(`${targetRepo.table}.${targetRepo.softDeleteColumn}`)} IS NULL`
              : "";
            const sql = `SELECT ${throughFirst} AS ${q("__tarva_gk")}, ${aggs} FROM ${q(targetRepo.table)} INNER JOIN ${q(rel.throughTable)} ON ${throughSecondLocal} = ${targetSecond} WHERE ${throughFirst} IN (${placeholders})${softFilter} GROUP BY ${throughFirst}`;
            const rows = await database.query(sql, localValues);
            for (const row of rows) {
              byKey.set(String(row["__tarva_gk"]), row);
            }
          }
          applyAggMap(
            relSpecs,
            (rec) => {
              const v = rec[localKey];
              return v === null || v === undefined ? undefined : String(v);
            },
            byKey,
          );
        } else if (rel.kind === "morphTo") {
          const idsByType = new Map<string, Set<SqlValue>>();
          for (const rec of out) {
            const t = rec[rel.morphTypeColumn];
            const id = rec[rel.morphIdColumn] as SqlValue;
            if (typeof t !== "string" || id === null || id === undefined) continue;
            let set = idsByType.get(t);
            if (!set) {
              set = new Set();
              idsByType.set(t, set);
            }
            set.add(id);
          }
          const byComposite = new Map<string, SqlRow>();
          for (const [morphType, ids] of idsByType.entries()) {
            const factory = rel.morphMap[morphType];
            if (!factory || ids.size === 0) continue;
            const targetRepo = factory();
            const idList = Array.from(ids);
            const placeholders = idList.map(() => "?").join(", ");
            const pkCol = q(targetRepo.primaryKey);
            const aggs = buildAggSelects(relSpecs, undefined, targetRepo.primaryKey);
            const softFilter = targetRepo.softDeleteColumn
              ? ` AND ${q(targetRepo.softDeleteColumn)} IS NULL`
              : "";
            const sql = `SELECT ${pkCol} AS ${q("__tarva_gk")}, ${aggs} FROM ${q(targetRepo.table)} WHERE ${pkCol} IN (${placeholders})${softFilter} GROUP BY ${pkCol}`;
            const rows = await database.query(sql, idList);
            for (const row of rows) {
              byComposite.set(`${morphType}:${String(row["__tarva_gk"])}`, row);
            }
          }
          applyAggMap(
            relSpecs,
            (rec) => {
              const t = rec[rel.morphTypeColumn];
              const id = rec[rel.morphIdColumn];
              return typeof t === "string" && id !== null && id !== undefined
                ? `${t}:${String(id)}`
                : undefined;
            },
            byComposite,
          );
        }
      }

      return out;
    },

    async attach(
      relationName: string,
      parentId: SqlValue,
      relatedIds: readonly SqlValue[],
      pivotData: Record<string, SqlValue> = {},
      db?: Database,
    ): Promise<void> {
      const spec = requirePivotRelation(relationName);
      const database = resolveDb(db);
      for (const relId of relatedIds) {
        await database.table(spec.pivotTable).insert({
          ...pivotData,
          [spec.foreignPivotKey]: parentId,
          [spec.relatedPivotKey]: relId,
        });
      }
    },

    async detach(
      relationName: string,
      parentId: SqlValue,
      relatedIds?: readonly SqlValue[],
      db?: Database,
    ): Promise<number> {
      const spec = requirePivotRelation(relationName);
      const database = resolveDb(db);
      let q = database.table(spec.pivotTable).where(spec.foreignPivotKey, parentId);
      if (relatedIds && relatedIds.length > 0) {
        q = q.whereIn(spec.relatedPivotKey, relatedIds);
      }
      return q.delete();
    },

    async sync(
      relationName: string,
      parentId: SqlValue,
      relatedIds: readonly SqlValue[],
      pivotData: Record<string, SqlValue> = {},
      db?: Database,
    ): Promise<void> {
      const database = resolveDb(db);
      await database.transaction(async () => {
        await repo.detach(relationName, parentId, undefined, database);
        await repo.attach(relationName, parentId, relatedIds, pivotData, database);
      });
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
