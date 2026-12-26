import { AsyncLocalStorage } from "node:async_hooks";
import { Current, HttpException } from "@tarvajs/core";
import { DB, Database } from "./database.js";
import { quoteIdent, toSqlTimestamp, type SqlDialect, type SqlRow, type SqlValue } from "./driver.js";
import { OptimisticLockException } from "./optimistic-lock.js";
import { QueryBuilder, type ComparisonOp } from "./query-builder.js";

const SUPPRESS_EVENTS = new AsyncLocalStorage<boolean>();
const EXISTENCE_COMPARE_OPS = new Set<string>(["=", "!=", "<>", "<", "<=", ">", ">="]);
let relAliasSeq = 0;

export interface ColumnCipher {
  encrypt(plaintext: string): string | Promise<string>;
  decrypt(ciphertext: string): string | Promise<string>;
}

export interface ColumnHasher {
  hash(plaintext: string): string | Promise<string>;
  /** Optional predicate to skip re-hashing values that are already hashed. */
  isHashed?(value: string): boolean;
}

export type ColumnHashFn = (plaintext: string) => string | Promise<string>;

export type ColumnCastKind =
  | "encrypted"
  | "encrypted:json"
  | "hashed"
  | "json"
  | "boolean"
  | "number"
  | "date";

export interface CustomColumnCast<TValue = unknown> {
  get(value: SqlValue): TValue | Promise<TValue>;
  set(value: TValue): SqlValue | Promise<SqlValue>;
}

export type ColumnCastSpec = ColumnCastKind | CustomColumnCast;

export interface ModelCastOptions {
  /** Cipher for `"encrypted"` and `"encrypted:json"` columns (compatible with `@tarvajs/security` `Encrypter`). */
  readonly cipher?: ColumnCipher;
  /** Direct encrypt function (alternative to `cipher`). */
  readonly encrypt?: (plaintext: string) => string | Promise<string>;
  /** Direct decrypt function (alternative to `cipher`). */
  readonly decrypt?: (ciphertext: string) => string | Promise<string>;
  /** Hasher object or hash function for `"hashed"` columns (compatible with `@tarvajs/security` `Hasher`). */
  readonly hasher?: ColumnHasher | ColumnHashFn;
  /** Direct hash function (alternative to `hasher`). */
  readonly hash?: ColumnHashFn;
  /** Optional predicate to skip re-hashing values that are already hashed. */
  readonly isHashed?: (value: string) => boolean;
}

export type RelationConstraint = (query: ModelQuery<SqlRow>) => void;

interface LoadNode {
  constraint?: RelationConstraint;
  readonly children: Map<string, LoadNode>;
}

const KNOWN_HASH_PREFIXES = [
  "$argon2id$",
  "$argon2i$",
  "$argon2d$",
  "$2a$",
  "$2b$",
  "$2y$",
  "$tarva-scrypt$",
  "$scrypt$",
  "$pbkdf2",
];

function defaultIsHashed(value: string): boolean {
  return KNOWN_HASH_PREFIXES.some((prefix) => value.startsWith(prefix));
}

function addPathToTree(
  tree: Map<string, LoadNode>,
  path: string,
  constraint?: RelationConstraint,
): void {
  const segments = path
    .split(".")
    .map((s) => s.trim())
    .filter((s) => s.length > 0);
  if (segments.length === 0) return;
  let current = tree;
  for (let i = 0; i < segments.length; i++) {
    const seg = segments[i]!;
    let node = current.get(seg);
    if (!node) {
      node = { children: new Map() };
      current.set(seg, node);
    }
    if (i === segments.length - 1 && constraint) {
      const prev = node.constraint;
      node.constraint = prev
        ? (q) => {
            prev(q);
            constraint(q);
          }
        : constraint;
    }
    current = node.children;
  }
}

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
      /**
       * Many-to-many through a pivot table that several models share, such as `taggables`.
       * `morphedByMany` is the other side, from the tag to one of those models.
       */
      readonly kind: "morphToMany" | "morphedByMany";
      readonly target: () => ModelRepository<SqlRow>;
      readonly pivotTable: string;
      /** The pivot column that names the model, such as `taggable_type`. */
      readonly morphTypeColumn: string;
      /** The value of that column for this relation, such as `"post"`. */
      readonly morphTypeValue: string;
      /** The pivot column with this model's key: `taggable_id`, or `tag_id` for `morphedByMany`. */
      readonly foreignPivotKey: string;
      /** The pivot column with the related model's key. */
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

type PivotRelationSpec = Extract<RelationSpec, { readonly relatedPivotKey: string }>;

function isPivotRelation(spec: RelationSpec): spec is PivotRelationSpec {
  return (
    spec.kind === "belongsToMany" || spec.kind === "morphToMany" || spec.kind === "morphedByMany"
  );
}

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
  /** Automatic column casts (`"encrypted"`, `"encrypted:json"`, `"hashed"`, `"json"`, `"boolean"`, `"number"`, `"date"`, or custom `{ get, set }`). */
  readonly casts?: Partial<Record<keyof T & string, ColumnCastSpec>> & Record<string, ColumnCastSpec>;
  /** Pluggable crypto/hash providers for `"encrypted"`, `"encrypted:json"`, and `"hashed"` column casts. */
  readonly castOptions?: ModelCastOptions;
  /** Shorthand: `Encrypter`-compatible cipher for `"encrypted"` casts. */
  readonly cipher?: ColumnCipher;
  /** Shorthand: `Hasher`-compatible object or hash function for `"hashed"` casts. */
  readonly hasher?: ColumnHasher | ColumnHashFn;
  readonly relations?: Record<string, RelationSpec>;
  readonly hooks?: ModelHooks<T>;
}

interface ModelRepositoryInternal<T extends SqlRow> extends ModelRepository<T> {
  readonly _relations: Record<string, RelationSpec>;
  _hydrateRow(row: SqlRow, applyCustomHydrate?: boolean): Promise<T>;
  _loadTree<R extends T = T>(
    records: readonly R[],
    tree: Map<string, LoadNode>,
    db?: Database,
  ): Promise<readonly (R & Record<string, unknown>)[]>;
}

/**
 * Model-aware fluent query builder extending `QueryBuilder<T>` with SQL-level relationship
 * existence filters (`has`, `doesntHave`, `whereHas`, `whereDoesntHave`, `whereRelation`),
 * automatic model hydration/casts, and chained eager loading (`with`, `withConstraint`).
 */
export class ModelQuery<T extends SqlRow = SqlRow> extends QueryBuilder<T> {
  private readonly repo: ModelRepositoryInternal<T>;
  private readonly eagerTree = new Map<string, LoadNode>();

  constructor(db: Database, repo: ModelRepositoryInternal<T>) {
    super(db, repo.table);
    this.repo = repo;
  }

  override clone(): ModelQuery<T> {
    const copy = new ModelQuery<T>(this.db, this.repo);
    this.copyStateTo(copy);
    for (const [k, v] of this.eagerTree.entries()) {
      copy.eagerTree.set(k, cloneLoadNode(v));
    }
    return copy;
  }

  /** Eager-loads one or more relation paths (including nested dotted paths like `"author.profile"`). */
  with(...relations: (string | readonly string[])[]): this {
    for (const item of relations) {
      if (Array.isArray(item)) {
        for (const p of item) addPathToTree(this.eagerTree, p);
      } else {
        addPathToTree(this.eagerTree, item as string);
      }
    }
    return this;
  }

  /** Eager-loads a relation path with a constraint callback applied to the target relation query. */
  withConstraint(relation: string, constraint: RelationConstraint): this {
    addPathToTree(this.eagerTree, relation, constraint);
    return this;
  }

  /** Filters models that have at least `count` (default `1`) related records for `relation`. */
  has(relation: string, op: ComparisonOp = ">=", count = 1): this {
    return this.addRelationExistence(relation, undefined, op, count, false);
  }

  /** Filters models that have zero related records for `relation` (`NOT EXISTS`). */
  doesntHave(relation: string): this {
    return this.addRelationExistence(relation, undefined, "=", 0, true);
  }

  /** Filters models that have related records for `relation` matching `callback`. */
  whereHas(
    relation: string,
    callback: RelationConstraint,
    op: ComparisonOp = ">=",
    count = 1,
  ): this {
    return this.addRelationExistence(relation, callback, op, count, false);
  }

  /** Filters models that do NOT have related records for `relation` matching `callback`. */
  whereDoesntHave(relation: string, callback: RelationConstraint): this {
    return this.addRelationExistence(relation, callback, "=", 0, true);
  }

  /** Shorthand for `whereHas(relation, (q) => q.where(column, opOrValue, value))`. */
  whereRelation(
    relation: string,
    column: string,
    opOrValue: SqlValue | ComparisonOp,
    value?: SqlValue,
  ): this {
    return this.whereHas(relation, (q) => {
      const col = column.includes(".") ? column : `${q.tableAlias ?? q.tableName}.${column}`;
      if (value !== undefined) {
        q.where(col, opOrValue as ComparisonOp, value);
      } else {
        q.where(col, opOrValue as SqlValue);
      }
    });
  }

  private addRelationExistence(
    relationPath: string,
    callback: RelationConstraint | undefined,
    op: ComparisonOp,
    count: number,
    negate: boolean,
  ): this {
    const normalizedOp = String(op).toUpperCase();
    if (!EXISTENCE_COMPARE_OPS.has(normalizedOp)) {
      throw new Error(`Unsupported relation count comparison operator: "${op}"`);
    }

    const dotIdx = relationPath.indexOf(".");
    if (dotIdx !== -1) {
      const head = relationPath.slice(0, dotIdx);
      const rest = relationPath.slice(dotIdx + 1);
      const nestedOp: ComparisonOp = negate ? ">=" : op;
      const nestedCount = negate ? 1 : count;
      const nestedCb: RelationConstraint = (sub) => {
        if (callback) {
          sub.whereHas(rest, callback, nestedOp, nestedCount);
        } else {
          sub.has(rest, nestedOp, nestedCount);
        }
      };
      return negate
        ? this.addRelationExistence(head, nestedCb, "=", 0, true)
        : this.addRelationExistence(head, nestedCb, ">=", 1, false);
    }

    const spec = this.repo._relations[relationPath];
    if (!spec) {
      throw new Error(`Relation "${relationPath}" is not defined on model "${this.repo.table}".`);
    }

    const parentRef = this.tableAlias ?? this.tableName;
    const useNotExists =
      negate ||
      (normalizedOp === "=" && count === 0) ||
      (normalizedOp === "<" && count === 1) ||
      (normalizedOp === "<=" && count === 0);
    const useExists =
      !negate && ((normalizedOp === ">=" && count === 1) || (normalizedOp === ">" && count === 0));

    if (spec.kind === "morphTo") {
      const entries = Object.entries(spec.morphMap);
      if (entries.length === 0) {
        return this.whereRaw(useNotExists ? "1 = 1" : "1 = 0");
      }
      const branches: string[] = [];
      const params: SqlValue[] = [];
      for (const [morphType, factory] of entries) {
        const targetRepo = factory() as ModelRepositoryInternal<SqlRow>;
        const sub = this.createCorrelatedSubquery(targetRepo, parentRef);
        const targetRef = sub.tableAlias ?? targetRepo.table;
        sub.whereColumn(`${targetRef}.${targetRepo.primaryKey}`, "=", `${parentRef}.${spec.morphIdColumn}`);
        if (callback) callback(sub);
        const compiled = useExists || useNotExists ? sub.toExistsSubquerySql() : sub.toCountSubquerySql();
        if (useExists || useNotExists) {
          branches.push(
            `(${this.q(`${parentRef}.${spec.morphTypeColumn}`)} = ? AND EXISTS (${compiled.sql}))`,
          );
          params.push(morphType, ...compiled.params);
        } else {
          branches.push(
            `(${this.q(`${parentRef}.${spec.morphTypeColumn}`)} = ? AND (${compiled.sql}) ${normalizedOp} ?)`,
          );
          params.push(morphType, ...compiled.params, count);
        }
      }
      const combined = branches.join(" OR ");
      return this.whereRaw(useNotExists ? `NOT (${combined})` : combined, params);
    }

    const targetRepo = spec.target() as ModelRepositoryInternal<SqlRow>;
    const sub = this.createCorrelatedSubquery(targetRepo, parentRef);
    const targetRef = sub.tableAlias ?? targetRepo.table;

    if (spec.kind === "hasMany" || spec.kind === "hasOne") {
      const localKey = spec.localKey ?? this.repo.primaryKey;
      sub.whereColumn(`${targetRef}.${spec.foreignKey}`, "=", `${parentRef}.${localKey}`);
    } else if (spec.kind === "belongsTo") {
      const ownerKey = spec.ownerKey ?? targetRepo.primaryKey;
      sub.whereColumn(`${targetRef}.${ownerKey}`, "=", `${parentRef}.${spec.foreignKey}`);
    } else if (isPivotRelation(spec)) {
      const localKey = spec.localKey ?? this.repo.primaryKey;
      const relatedKey = spec.relatedKey ?? targetRepo.primaryKey;
      sub.join(
        spec.pivotTable,
        `${spec.pivotTable}.${spec.relatedPivotKey}`,
        "=",
        `${targetRef}.${relatedKey}`,
      );
      sub.whereColumn(`${spec.pivotTable}.${spec.foreignPivotKey}`, "=", `${parentRef}.${localKey}`);
      if (spec.kind !== "belongsToMany") {
        sub.where(`${spec.pivotTable}.${spec.morphTypeColumn}`, spec.morphTypeValue);
      }
    } else if (spec.kind === "hasManyThrough" || spec.kind === "hasOneThrough") {
      const localKey = spec.localKey ?? this.repo.primaryKey;
      const secondLocalKey = spec.secondLocalKey ?? "id";
      sub.join(
        spec.throughTable,
        `${spec.throughTable}.${secondLocalKey}`,
        "=",
        `${targetRef}.${spec.secondKey}`,
      );
      sub.whereColumn(`${spec.throughTable}.${spec.firstKey}`, "=", `${parentRef}.${localKey}`);
    } else if (spec.kind === "morphMany" || spec.kind === "morphOne") {
      const localKey = spec.localKey ?? this.repo.primaryKey;
      sub.where(`${targetRef}.${spec.morphTypeColumn}`, spec.morphTypeValue);
      sub.whereColumn(`${targetRef}.${spec.morphIdColumn}`, "=", `${parentRef}.${localKey}`);
    }

    if (callback) {
      callback(sub);
    }

    if (useNotExists) {
      const compiled = sub.toExistsSubquerySql();
      return this.whereRaw(`NOT EXISTS (${compiled.sql})`, compiled.params);
    }
    if (useExists) {
      const compiled = sub.toExistsSubquerySql();
      return this.whereRaw(`EXISTS (${compiled.sql})`, compiled.params);
    }
    const compiled = sub.toCountSubquerySql();
    return this.whereRaw(`(${compiled.sql}) ${normalizedOp} ?`, [...compiled.params, count]);
  }

  private createCorrelatedSubquery(
    targetRepo: ModelRepositoryInternal<SqlRow>,
    parentRef: string,
  ): ModelQuery<SqlRow> {
    const sub = new ModelQuery<SqlRow>(this.db, targetRepo);
    if (targetRepo.table === parentRef) {
      sub.tableAlias = `__tarva_rel_${++relAliasSeq}`;
    }
    const targetRef = sub.tableAlias ?? targetRepo.table;
    if (targetRepo.softDeleteColumn) {
      sub.whereNull(`${targetRef}.${targetRepo.softDeleteColumn}`);
    }
    return sub;
  }

  override async get(): Promise<readonly T[]> {
    const rows = await super.get();
    const applyCustomHydrate = !this.hasExplicitSelect();
    const hydrated: T[] = [];
    for (const row of rows) {
      hydrated.push(await this.repo._hydrateRow(row, applyCustomHydrate));
    }
    if (this.eagerTree.size > 0 && hydrated.length > 0) {
      return (await this.repo._loadTree(hydrated, this.eagerTree, this.db)) as readonly T[];
    }
    return hydrated;
  }
}

function cloneLoadNode(node: LoadNode): LoadNode {
  const children = new Map<string, LoadNode>();
  for (const [k, v] of node.children.entries()) {
    children.set(k, cloneLoadNode(v));
  }
  return { constraint: node.constraint, children };
}

export interface ModelRepository<T extends SqlRow> {
  readonly table: string;
  readonly primaryKey: string;
  readonly versionColumn: string | undefined;
  readonly softDeleteColumn: string | undefined;
  query(db?: Database): ModelQuery<T>;
  withTrashed(db?: Database): ModelQuery<T>;
  onlyTrashed(db?: Database): ModelQuery<T>;
  /** Filters models having related records for `relation` (supports dotted paths and count comparisons). */
  has(relation: string, op?: ComparisonOp, count?: number, db?: Database): ModelQuery<T>;
  /** Filters models having no related records for `relation` (`NOT EXISTS`). */
  doesntHave(relation: string, db?: Database): ModelQuery<T>;
  /** Filters models having related records matching `callback`. */
  whereHas(
    relation: string,
    callback: RelationConstraint,
    op?: ComparisonOp,
    count?: number,
    db?: Database,
  ): ModelQuery<T>;
  /** Filters models having no related records matching `callback`. */
  whereDoesntHave(relation: string, callback: RelationConstraint, db?: Database): ModelQuery<T>;
  /** Shorthand for `whereHas(relation, (q) => q.where(column, opOrValue, value))`. */
  whereRelation(relation: string, column: string, value: SqlValue, db?: Database): ModelQuery<T>;
  whereRelation(
    relation: string,
    column: string,
    op: ComparisonOp,
    value: SqlValue,
    db?: Database,
  ): ModelQuery<T>;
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
  /**
   * Batch-loads named relations (including nested dotted paths like `"author.profile"` or
   * `["posts.comments", "tags"]`) onto a list of records with zero N+1 queries.
   */
  load<R extends T = T>(
    records: readonly R[],
    relationNames: string | readonly string[],
    db?: Database,
  ): Promise<readonly (R & Record<string, unknown>)[]>;
  /**
   * Batch-loads a relation (including nested dotted paths) with a constraint callback applied
   * to the target relation query, or a map of relation paths to constraint callbacks.
   */
  loadWith<R extends T = T>(
    records: readonly R[],
    relation: string,
    constraint: RelationConstraint,
    db?: Database,
  ): Promise<readonly (R & Record<string, unknown>)[]>;
  loadWith<R extends T = T>(
    records: readonly R[],
    constraints: Record<string, RelationConstraint>,
    db?: Database,
  ): Promise<readonly (R & Record<string, unknown>)[]>;
  /** Computes related counts/sums/avgs/mins/maxes/exists onto a list of records. */
  loadAggregates<R extends T = T>(
    records: readonly R[],
    specs: readonly AggregateSpec[],
    db?: Database,
  ): Promise<readonly (R & Record<string, unknown>)[]>;
  /** Attaches related IDs on a `belongsToMany` or `morphToMany` pivot table (with optional extra pivot data). */
  attach(
    relationName: string,
    parentId: SqlValue,
    relatedIds: readonly SqlValue[],
    pivotData?: Record<string, SqlValue>,
    db?: Database,
  ): Promise<void>;
  /** Detaches related IDs (all if omitted, none for an empty list) from a pivot table. */
  detach(
    relationName: string,
    parentId: SqlValue,
    relatedIds?: readonly SqlValue[],
    db?: Database,
  ): Promise<number>;
  /** Replaces all attached IDs on a `belongsToMany` or `morphToMany` pivot table atomically. */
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
  const customHydrate = config.hydrate;
  const relations = config.relations ?? {};
  const hooks = config.hooks;

  const castEntries = Object.entries(config.casts ?? {}).filter(
    (entry): entry is [string, ColumnCastSpec] => entry[1] !== undefined,
  );
  const timestampColumns = [
    ...(config.timestamps ? ["created_at", "updated_at"] : []),
    ...(softDelCol ? [softDelCol] : []),
  ];
  const castOpts = config.castOptions;
  const cipherObj = castOpts?.cipher ?? config.cipher;
  const encryptFn =
    castOpts?.encrypt ?? (cipherObj ? (v: string) => cipherObj.encrypt(v) : undefined);
  const decryptFn =
    castOpts?.decrypt ?? (cipherObj ? (v: string) => cipherObj.decrypt(v) : undefined);
  const hasherObj = castOpts?.hasher ?? config.hasher;
  const hashFn =
    castOpts?.hash ??
    (typeof hasherObj === "function"
      ? hasherObj
      : hasherObj
        ? (v: string) => hasherObj.hash(v)
        : undefined);
  const isHashedFn =
    castOpts?.isHashed ??
    (typeof hasherObj === "object" && hasherObj?.isHashed
      ? (v: string) => hasherObj.isHashed!(v)
      : defaultIsHashed);

  for (const [col, spec] of castEntries) {
    if ((spec === "encrypted" || spec === "encrypted:json") && (!encryptFn || !decryptFn)) {
      throw new Error(
        `Model "${config.table}" declares "${spec}" cast on column "${col}" without a cipher or encrypt/decrypt provider.`,
      );
    }
    if (spec === "hashed" && !hashFn) {
      throw new Error(
        `Model "${config.table}" declares "hashed" cast on column "${col}" without a hasher or hash function.`,
      );
    }
  }

  const applyWriteCasts = async (payload: Record<string, SqlValue>): Promise<void> => {
    for (const [col, spec] of castEntries) {
      if (!(col in payload)) continue;
      const raw = payload[col] as unknown;
      if (raw === undefined) continue;
      if (typeof spec === "object") {
        payload[col] = await spec.set(raw);
        continue;
      }
      if (raw === null) {
        payload[col] = null;
        continue;
      }
      if (spec === "encrypted") {
        const plain = typeof raw === "string" ? raw : String(raw);
        payload[col] = await encryptFn!(plain);
      } else if (spec === "encrypted:json") {
        payload[col] = await encryptFn!(JSON.stringify(raw));
      } else if (spec === "hashed") {
        const plain = String(raw);
        payload[col] = isHashedFn(plain) ? plain : await hashFn!(plain);
      } else if (spec === "json") {
        payload[col] = JSON.stringify(raw);
      } else if (spec === "boolean") {
        payload[col] = Boolean(raw);
      } else if (spec === "number") {
        payload[col] = Number(raw);
      } else if (spec === "date") {
        payload[col] = raw instanceof Date ? raw : toSqlTimestamp(String(raw));
      }
    }
    for (const col of timestampColumns) {
      if (payload[col] !== undefined) payload[col] = toSqlTimestamp(payload[col]);
    }
  };

  const hydrateRow = async (row: SqlRow, applyCustomHydrate = true): Promise<T> => {
    const copy: Record<string, unknown> = { ...row };
    for (const [col, spec] of castEntries) {
      if (!(col in copy)) continue;
      const raw = copy[col] as SqlValue | undefined;
      if (raw === undefined || raw === null) {
        copy[col] = raw ?? null;
        continue;
      }
      if (typeof spec === "object") {
        copy[col] = await spec.get(raw);
      } else if (spec === "encrypted") {
        copy[col] = await decryptFn!(String(raw));
      } else if (spec === "encrypted:json") {
        const plain = await decryptFn!(String(raw));
        copy[col] = JSON.parse(plain);
      } else if (spec === "hashed") {
        copy[col] = raw;
      } else if (spec === "json") {
        copy[col] = typeof raw === "string" ? JSON.parse(raw) : raw;
      } else if (spec === "boolean") {
        copy[col] = Boolean(raw);
      } else if (spec === "number") {
        copy[col] = Number(raw);
      } else if (spec === "date") {
        copy[col] = raw instanceof Date ? raw : new Date(String(raw));
      }
    }
    return applyCustomHydrate && customHydrate ? customHydrate(copy) : (copy as T);
  };

  const resolveDb = (db?: Database): Database => db ?? DB.current();
  const nowIso = (): string =>
    (Current.hasApp() ? Current.app().clock.now() : new Date()).toISOString();
  const eventsEnabled = (): boolean => !SUPPRESS_EVENTS.getStore();

  const requirePivotRelation = (relationName: string) => {
    const spec = relations[relationName];
    if (!spec || !isPivotRelation(spec)) {
      throw new Error(
        `Relation "${relationName}" on "${config.table}" is not a belongsToMany or morphToMany relation.`,
      );
    }
    return spec;
  };

  /** The rows of a pivot table that belong to a relation, as a table may serve several models. */
  const pivotRows = (spec: PivotRelationSpec, database: Database) => {
    const q = database.table(spec.pivotTable);
    return spec.kind === "belongsToMany" ? q : q.where(spec.morphTypeColumn, spec.morphTypeValue);
  };

  const repo: ModelRepositoryInternal<T> = {
    table: config.table,
    primaryKey: pk,
    versionColumn: versionCol,
    softDeleteColumn: softDelCol,
    _relations: relations,
    _hydrateRow: hydrateRow,

    query(db?: Database): ModelQuery<T> {
      const q = new ModelQuery<T>(resolveDb(db), repo);
      if (softDelCol) q.whereNull(softDelCol);
      return q;
    },

    withTrashed(db?: Database): ModelQuery<T> {
      return new ModelQuery<T>(resolveDb(db), repo);
    },

    onlyTrashed(db?: Database): ModelQuery<T> {
      const q = new ModelQuery<T>(resolveDb(db), repo);
      if (softDelCol) q.whereNotNull(softDelCol);
      return q;
    },

    has(
      relation: string,
      op: ComparisonOp = ">=",
      count = 1,
      db?: Database,
    ): ModelQuery<T> {
      return repo.query(db).has(relation, op, count);
    },

    doesntHave(relation: string, db?: Database): ModelQuery<T> {
      return repo.query(db).doesntHave(relation);
    },

    whereHas(
      relation: string,
      callback: RelationConstraint,
      op: ComparisonOp = ">=",
      count = 1,
      db?: Database,
    ): ModelQuery<T> {
      return repo.query(db).whereHas(relation, callback, op, count);
    },

    whereDoesntHave(
      relation: string,
      callback: RelationConstraint,
      db?: Database,
    ): ModelQuery<T> {
      return repo.query(db).whereDoesntHave(relation, callback);
    },

    whereRelation(
      relation: string,
      column: string,
      opOrValue: SqlValue | ComparisonOp,
      valueOrDb?: SqlValue | Database,
      maybeDb?: Database,
    ): ModelQuery<T> {
      if (valueOrDb instanceof Database) {
        return repo.query(valueOrDb).whereRelation(relation, column, opOrValue as SqlValue);
      }
      if (valueOrDb !== undefined) {
        return repo
          .query(maybeDb)
          .whereRelation(relation, column, opOrValue as ComparisonOp, valueOrDb);
      }
      return repo.query(maybeDb).whereRelation(relation, column, opOrValue as SqlValue);
    },

    async all(db?: Database): Promise<readonly T[]> {
      return repo.query(db).get();
    },

    async find(id: SqlValue, db?: Database): Promise<T | undefined> {
      return repo.query(db).where(pk, id).first();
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
      await applyWriteCasts(payload);

      const id =
        payload[pk] !== undefined
          ? (await database.table(config.table).insert(payload), payload[pk] as number | string)
          : await database.table(config.table).insertGetId(payload, pk);

      const created = await database.table<T>(config.table).where(pk, id).first();
      if (!created) {
        throw new Error(`Failed to reload newly created row from "${config.table}".`);
      }
      const hydrated = await hydrateRow(created);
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
      await applyWriteCasts(payload);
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
      await applyWriteCasts(values);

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
      const hydrated = await hydrateRow(updated);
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
        const patch: Record<string, SqlValue> = { [softDelCol]: toSqlTimestamp(nowIso()) };
        if (timestamps) patch["updated_at"] = toSqlTimestamp(nowIso());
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
      if (timestamps) patch["updated_at"] = toSqlTimestamp(nowIso());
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

    async _loadTree<R extends T = T>(
      records: readonly R[],
      tree: Map<string, LoadNode>,
      db?: Database,
    ): Promise<readonly (R & Record<string, unknown>)[]> {
      if (records.length === 0 || tree.size === 0) {
        return records.map((r) => ({ ...r })) as readonly (R & Record<string, unknown>)[];
      }
      const database = resolveDb(db);
      const out = records.map((r) => ({ ...r })) as Array<R & Record<string, unknown>>;

      const loadChildrenForArrayRelation = async (
        relName: string,
        targetRepo: ModelRepositoryInternal<SqlRow>,
        childrenTree: Map<string, LoadNode>,
      ): Promise<void> => {
        if (childrenTree.size === 0) return;
        const flat: SqlRow[] = [];
        const refs: Array<{ parentIdx: number; itemIdx: number; pivot?: unknown }> = [];
        for (let pIdx = 0; pIdx < out.length; pIdx++) {
          const list = (out[pIdx] as Record<string, unknown>)[relName] as SqlRow[] | undefined;
          if (!Array.isArray(list)) continue;
          for (let iIdx = 0; iIdx < list.length; iIdx++) {
            const item = list[iIdx]!;
            const pivot = "pivot" in item ? item["pivot"] : undefined;
            flat.push(item);
            refs.push({ parentIdx: pIdx, itemIdx: iIdx, pivot });
          }
        }
        if (flat.length === 0) return;
        const loaded = await targetRepo._loadTree(flat, childrenTree, database);
        for (let i = 0; i < refs.length; i++) {
          const ref = refs[i]!;
          const enriched =
            ref.pivot !== undefined ? { ...loaded[i]!, pivot: ref.pivot } : loaded[i]!;
          const list = (out[ref.parentIdx] as Record<string, unknown>)[relName] as SqlRow[];
          list[ref.itemIdx] = enriched;
        }
      };

      const loadChildrenForSingleRelation = async (
        relName: string,
        targetRepo: ModelRepositoryInternal<SqlRow>,
        childrenTree: Map<string, LoadNode>,
      ): Promise<void> => {
        if (childrenTree.size === 0) return;
        const uniqueItems: SqlRow[] = [];
        const refToUniqueIdx = new Map<SqlRow, number>();
        const parentMap: Array<{ parentIdx: number; uniqueIdx: number }> = [];
        for (let pIdx = 0; pIdx < out.length; pIdx++) {
          const item = (out[pIdx] as Record<string, unknown>)[relName] as SqlRow | null | undefined;
          if (!item || typeof item !== "object") continue;
          let uIdx = refToUniqueIdx.get(item);
          if (uIdx === undefined) {
            uIdx = uniqueItems.length;
            uniqueItems.push(item);
            refToUniqueIdx.set(item, uIdx);
          }
          parentMap.push({ parentIdx: pIdx, uniqueIdx: uIdx });
        }
        if (uniqueItems.length === 0) return;
        const loaded = await targetRepo._loadTree(uniqueItems, childrenTree, database);
        for (const entry of parentMap) {
          (out[entry.parentIdx] as Record<string, unknown>)[relName] = loaded[entry.uniqueIdx]!;
        }
      };

      for (const [name, node] of tree.entries()) {
        const spec = relations[name];
        if (!spec) {
          throw new Error(`Relation "${name}" is not defined on model "${config.table}".`);
        }
        const constraint = node.constraint;

        if (spec.kind === "belongsTo") {
          const targetRepo = spec.target() as ModelRepositoryInternal<SqlRow>;
          const ownerKey = spec.ownerKey ?? targetRepo.primaryKey;
          const fkValues = Array.from(
            new Set(
              out
                .map((r) => r[spec.foreignKey] as SqlValue)
                .filter((v): v is Exclude<SqlValue, null> => v !== null && v !== undefined),
            ),
          );
          let related: readonly SqlRow[] = [];
          if (fkValues.length > 0) {
            const q = targetRepo.query(database).whereIn(ownerKey, fkValues);
            if (constraint) constraint(q);
            related = await q.get();
          }
          const byKey = new Map<string, SqlRow>();
          for (const row of related) {
            byKey.set(String(row[ownerKey]), row);
          }
          for (const rec of out) {
            const fk = rec[spec.foreignKey];
            (rec as Record<string, unknown>)[name] =
              fk === null || fk === undefined ? null : (byKey.get(String(fk)) ?? null);
          }
          await loadChildrenForSingleRelation(name, targetRepo, node.children);
        } else if (spec.kind === "hasMany" || spec.kind === "hasOne") {
          const targetRepo = spec.target() as ModelRepositoryInternal<SqlRow>;
          const localKey = spec.localKey ?? pk;
          const localValues = Array.from(
            new Set(
              out
                .map((r) => r[localKey] as SqlValue)
                .filter((v): v is Exclude<SqlValue, null> => v !== null && v !== undefined),
            ),
          );
          let related: readonly SqlRow[] = [];
          if (localValues.length > 0) {
            const q = targetRepo.query(database).whereIn(spec.foreignKey, localValues);
            if (constraint) constraint(q);
            related = await q.get();
          }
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
            (rec as Record<string, unknown>)[name] =
              spec.kind === "hasOne" ? (list[0] ?? null) : [...list];
          }
          if (spec.kind === "hasOne") {
            await loadChildrenForSingleRelation(name, targetRepo, node.children);
          } else {
            await loadChildrenForArrayRelation(name, targetRepo, node.children);
          }
        } else if (isPivotRelation(spec)) {
          const targetRepo = spec.target() as ModelRepositoryInternal<SqlRow>;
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
              : await pivotRows(spec, database).whereIn(spec.foreignPivotKey, localValues).get();
          const relatedIds = Array.from(
            new Set(
              pivots
                .map((p) => p[spec.relatedPivotKey] as SqlValue)
                .filter((v): v is Exclude<SqlValue, null> => v !== null && v !== undefined),
            ),
          );
          let relatedRows: readonly SqlRow[] = [];
          if (relatedIds.length > 0) {
            const q = targetRepo.query(database).whereIn(relatedKey, relatedIds);
            if (constraint) constraint(q);
            relatedRows = await q.get();
          }
          const relatedById = new Map<string, SqlRow>();
          const orderIndex = new Map<string, number>();
          relatedRows.forEach((row, idx) => {
            const k = String(row[relatedKey]);
            relatedById.set(k, row);
            orderIndex.set(k, idx);
          });
          const grouped = new Map<string, Array<{ order: number; entry: SqlRow }>>();
          for (const pivot of pivots) {
            const parentK = String(pivot[spec.foreignPivotKey]);
            const relK = String(pivot[spec.relatedPivotKey]);
            const rel = relatedById.get(relK);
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
            list.push({ order: orderIndex.get(relK) ?? 0, entry });
          }
          for (const rec of out) {
            const lk = rec[localKey];
            const items = lk === null || lk === undefined ? [] : (grouped.get(String(lk)) ?? []);
            if (constraint) {
              items.sort((a, b) => a.order - b.order);
            }
            (rec as Record<string, unknown>)[name] = items.map((i) => i.entry);
          }
          await loadChildrenForArrayRelation(name, targetRepo, node.children);
        } else if (spec.kind === "hasManyThrough" || spec.kind === "hasOneThrough") {
          const targetRepo = spec.target() as ModelRepositoryInternal<SqlRow>;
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
          let targetRows: readonly SqlRow[] = [];
          if (throughIds.length > 0) {
            const q = targetRepo.query(database).whereIn(spec.secondKey, throughIds);
            if (constraint) constraint(q);
            targetRows = await q.get();
          }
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
              spec.kind === "hasOneThrough" ? (list[0] ?? null) : [...list];
          }
          if (spec.kind === "hasOneThrough") {
            await loadChildrenForSingleRelation(name, targetRepo, node.children);
          } else {
            await loadChildrenForArrayRelation(name, targetRepo, node.children);
          }
        } else if (spec.kind === "morphMany" || spec.kind === "morphOne") {
          const targetRepo = spec.target() as ModelRepositoryInternal<SqlRow>;
          const localKey = spec.localKey ?? pk;
          const localValues = Array.from(
            new Set(
              out
                .map((r) => r[localKey] as SqlValue)
                .filter((v): v is Exclude<SqlValue, null> => v !== null && v !== undefined),
            ),
          );
          let related: readonly SqlRow[] = [];
          if (localValues.length > 0) {
            const q = targetRepo
              .query(database)
              .where(spec.morphTypeColumn, spec.morphTypeValue)
              .whereIn(spec.morphIdColumn, localValues);
            if (constraint) constraint(q);
            related = await q.get();
          }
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
            (rec as Record<string, unknown>)[name] =
              spec.kind === "morphOne" ? (list[0] ?? null) : [...list];
          }
          if (spec.kind === "morphOne") {
            await loadChildrenForSingleRelation(name, targetRepo, node.children);
          } else {
            await loadChildrenForArrayRelation(name, targetRepo, node.children);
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
            const targetRepo = factory() as ModelRepositoryInternal<SqlRow>;
            const q = targetRepo.query(database).whereIn(targetRepo.primaryKey, Array.from(ids));
            if (constraint) constraint(q);
            let rows = await q.get();
            if (node.children.size > 0 && rows.length > 0) {
              rows = await targetRepo._loadTree(rows, node.children, database);
            }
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

    async load<R extends T = T>(
      records: readonly R[],
      relationNames: string | readonly string[],
      db?: Database,
    ): Promise<readonly (R & Record<string, unknown>)[]> {
      const paths = typeof relationNames === "string" ? [relationNames] : relationNames;
      if (records.length === 0 || paths.length === 0) {
        return records.map((r) => ({ ...r })) as readonly (R & Record<string, unknown>)[];
      }
      const tree = new Map<string, LoadNode>();
      for (const path of paths) {
        addPathToTree(tree, path);
      }
      return repo._loadTree(records, tree, db);
    },

    async loadWith<R extends T = T>(
      records: readonly R[],
      relationOrMap: string | Record<string, RelationConstraint>,
      constraintOrDb?: RelationConstraint | Database,
      maybeDb?: Database,
    ): Promise<readonly (R & Record<string, unknown>)[]> {
      const tree = new Map<string, LoadNode>();
      let database: Database | undefined;
      if (typeof relationOrMap === "string") {
        addPathToTree(tree, relationOrMap, constraintOrDb as RelationConstraint);
        database = maybeDb;
      } else {
        for (const [path, cb] of Object.entries(relationOrMap)) {
          addPathToTree(tree, path, cb);
        }
        database = constraintOrDb as Database | undefined;
      }
      if (records.length === 0 || tree.size === 0) {
        return records.map((r) => ({ ...r })) as readonly (R & Record<string, unknown>)[];
      }
      return repo._loadTree(records, tree, database);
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
        } else if (isPivotRelation(rel)) {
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
            const typeFilter =
              rel.kind === "belongsToMany"
                ? ""
                : ` AND ${q(`${rel.pivotTable}.${rel.morphTypeColumn}`)} = ?`;
            const aggs = buildAggSelects(relSpecs, targetRepo.table, targetRepo.primaryKey);
            const softFilter = targetRepo.softDeleteColumn
              ? ` AND ${q(`${targetRepo.table}.${targetRepo.softDeleteColumn}`)} IS NULL`
              : "";
            const sql = `SELECT ${pivotFk} AS ${q("__tarva_gk")}, ${aggs} FROM ${q(targetRepo.table)} INNER JOIN ${q(rel.pivotTable)} ON ${pivotRelKey} = ${targetRelKey} WHERE ${pivotFk} IN (${placeholders})${typeFilter}${softFilter} GROUP BY ${pivotFk}`;
            const rows = await database.query(
              sql,
              rel.kind === "belongsToMany" ? localValues : [...localValues, rel.morphTypeValue],
            );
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
          ...(spec.kind === "belongsToMany" ? {} : { [spec.morphTypeColumn]: spec.morphTypeValue }),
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
      if (relatedIds?.length === 0) return 0;
      let q = pivotRows(spec, resolveDb(db)).where(spec.foreignPivotKey, parentId);
      if (relatedIds) {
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
