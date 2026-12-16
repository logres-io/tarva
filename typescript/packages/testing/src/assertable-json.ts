export type JsonType =
  | "string"
  | "number"
  | "integer"
  | "double"
  | "boolean"
  | "object"
  | "array"
  | "null";

export function deepEqual(a: unknown, b: unknown): boolean {
  if (Object.is(a, b)) return true;
  if (typeof a !== typeof b || a === null || b === null) return false;
  if (Array.isArray(a) || Array.isArray(b)) {
    if (!Array.isArray(a) || !Array.isArray(b) || a.length !== b.length) return false;
    for (let i = 0; i < a.length; i++) {
      if (!deepEqual(a[i], b[i])) return false;
    }
    return true;
  }
  if (typeof a === "object" && typeof b === "object") {
    const aObj = a as Record<string, unknown>;
    const bObj = b as Record<string, unknown>;
    const aKeys = Object.keys(aObj);
    const bKeys = Object.keys(bObj);
    if (aKeys.length !== bKeys.length) return false;
    for (const k of aKeys) {
      if (!Object.prototype.hasOwnProperty.call(bObj, k)) return false;
      if (!deepEqual(aObj[k], bObj[k])) return false;
    }
    return true;
  }
  return false;
}

function matchesJsonType(value: unknown, expected: JsonType): boolean {
  switch (expected) {
    case "null":
      return value === null;
    case "array":
      return Array.isArray(value);
    case "object":
      return value !== null && typeof value === "object" && !Array.isArray(value);
    case "string":
      return typeof value === "string";
    case "boolean":
      return typeof value === "boolean";
    case "number":
      return typeof value === "number" && Number.isFinite(value);
    case "integer":
      return typeof value === "number" && Number.isInteger(value);
    case "double":
      return typeof value === "number" && Number.isFinite(value) && !Number.isInteger(value);
  }
}

function describeJsonType(value: unknown): string {
  if (value === null) return "null";
  if (Array.isArray(value)) return "array";
  if (typeof value === "number") return Number.isInteger(value) ? "integer" : "double";
  return typeof value;
}

function resolvePath(
  root: unknown,
  dotPath: string,
): { found: true; value: unknown } | { found: false } {
  const segments = dotPath.split(".");
  let cur: unknown = root;
  for (const seg of segments) {
    if (cur === null || cur === undefined || typeof cur !== "object") {
      return { found: false };
    }
    if (Array.isArray(cur)) {
      if (!/^\d+$/.test(seg)) return { found: false };
      const idx = Number.parseInt(seg, 10);
      if (idx < 0 || idx >= cur.length) return { found: false };
      cur = cur[idx];
    } else {
      const obj = cur as Record<string, unknown>;
      if (!Object.prototype.hasOwnProperty.call(obj, seg)) {
        return { found: false };
      }
      cur = obj[seg];
    }
  }
  return { found: true, value: cur };
}

function itemCount(target: unknown, label: string): number {
  if (Array.isArray(target)) return target.length;
  if (target !== null && typeof target === "object") return Object.keys(target).length;
  throw new Error(`${label}: expected array or object to count, got ${describeJsonType(target)}`);
}

/**
 * Fluent JSON assertion helper with Laravel-style strict unasserted-key enforcement.
 * Throws from `.interacted()` (automatically invoked at the end of `assertJson(fn)`)
 * if any top-level keys remain unasserted unless `.etc()` was called.
 */
export class AssertableJson {
  private readonly interactedKeys = new Set<string>();
  private etcCalled = false;

  constructor(
    private readonly data: unknown,
    private readonly basePath = "$",
  ) {}

  private formatPath(path?: string): string {
    return path ? `${this.basePath}.${path}` : this.basePath;
  }

  private markInteracted(dotPath: string): void {
    const rootSeg = dotPath.split(".")[0];
    if (rootSeg !== undefined && rootSeg !== "") {
      this.interactedKeys.add(rootSeg);
    }
  }

  private requirePath(dotPath: string): unknown {
    const resolved = resolvePath(this.data, dotPath);
    if (!resolved.found) {
      throw new Error(`Property '${this.formatPath(dotPath)}' does not exist.`);
    }
    this.markInteracted(dotPath);
    return resolved.value;
  }

  where(
    path: string,
    expectedOrFn: unknown | ((value: unknown) => boolean | void),
  ): this {
    const actual = this.requirePath(path);
    if (typeof expectedOrFn === "function") {
      const result = (expectedOrFn as (v: unknown) => boolean | void)(actual);
      if (result === false) {
        throw new Error(
          `Property '${this.formatPath(path)}' failed predicate check (actual: ${JSON.stringify(actual)}).`,
        );
      }
      return this;
    }
    if (!deepEqual(actual, expectedOrFn)) {
      throw new Error(
        `Property '${this.formatPath(path)}' mismatch: expected ${JSON.stringify(expectedOrFn)}, got ${JSON.stringify(actual)}.`,
      );
    }
    return this;
  }

  whereNot(path: string, value: unknown): this {
    const actual = this.requirePath(path);
    if (deepEqual(actual, value)) {
      throw new Error(
        `Property '${this.formatPath(path)}' was unexpectedly equal to ${JSON.stringify(value)}.`,
      );
    }
    return this;
  }

  whereType(path: string, type: JsonType | readonly JsonType[]): this {
    const actual = this.requirePath(path);
    const allowed = Array.isArray(type) ? type : [type];
    const ok = allowed.some((t) => matchesJsonType(actual, t));
    if (!ok) {
      throw new Error(
        `Property '${this.formatPath(path)}' type mismatch: expected ${allowed.join(" | ")}, got ${describeJsonType(actual)} (${JSON.stringify(actual)}).`,
      );
    }
    return this;
  }

  whereContains(path: string, item: unknown): this {
    const actual = this.requirePath(path);
    if (!Array.isArray(actual)) {
      throw new Error(
        `Property '${this.formatPath(path)}': expected array for whereContains, got ${describeJsonType(actual)}.`,
      );
    }
    if (!actual.some((el) => deepEqual(el, item))) {
      throw new Error(
        `Property '${this.formatPath(path)}' does not contain ${JSON.stringify(item)} (actual: ${JSON.stringify(actual)}).`,
      );
    }
    return this;
  }

  has(
    path: string,
    countOrFn?: number | ((json: AssertableJson) => void),
    fn?: (json: AssertableJson) => void,
  ): this {
    const target = this.requirePath(path);
    if (typeof countOrFn === "number") {
      const actualCount = itemCount(target, `Property '${this.formatPath(path)}'`);
      if (actualCount !== countOrFn) {
        throw new Error(
          `Property '${this.formatPath(path)}': expected count ${countOrFn}, got ${actualCount}.`,
        );
      }
      if (fn) {
        const firstVal = Array.isArray(target)
          ? target[0]
          : target !== null && typeof target === "object"
            ? Object.values(target)[0]
            : undefined;
        if (firstVal === undefined && actualCount === 0) {
          throw new Error(`Property '${this.formatPath(path)}' is empty; cannot scope into first element.`);
        }
        const child = new AssertableJson(firstVal, `${this.formatPath(path)}.0`);
        fn(child);
        child.interacted();
      }
      return this;
    }
    if (typeof countOrFn === "function") {
      const child = new AssertableJson(target, this.formatPath(path));
      countOrFn(child);
      child.interacted();
    }
    return this;
  }

  hasAll(keys: readonly string[]): this {
    for (const k of keys) {
      this.has(k);
    }
    return this;
  }

  hasAny(keys: readonly string[]): this {
    let foundAny = false;
    for (const k of keys) {
      const resolved = resolvePath(this.data, k);
      if (resolved.found) {
        foundAny = true;
        this.markInteracted(k);
      }
    }
    if (!foundAny) {
      throw new Error(
        `Expected at least one of [${keys.join(", ")}] to exist at '${this.basePath}'.`,
      );
    }
    return this;
  }

  missing(path: string): this {
    const resolved = resolvePath(this.data, path);
    if (resolved.found) {
      throw new Error(
        `Property '${this.formatPath(path)}' was expected to be missing, but exists with value ${JSON.stringify(resolved.value)}.`,
      );
    }
    return this;
  }

  missingAll(keys: readonly string[]): this {
    for (const k of keys) {
      this.missing(k);
    }
    return this;
  }

  count(expected: number): this;
  count(path: string, expected: number): this;
  count(pathOrExpected: string | number, maybeExpected?: number): this {
    if (typeof pathOrExpected === "number") {
      const actualCount = itemCount(this.data, `JSON at '${this.basePath}'`);
      if (actualCount !== pathOrExpected) {
        throw new Error(
          `JSON at '${this.basePath}': expected count ${pathOrExpected}, got ${actualCount}.`,
        );
      }
      return this;
    }
    const expected = maybeExpected!;
    const target = this.requirePath(pathOrExpected);
    const actualCount = itemCount(target, `Property '${this.formatPath(pathOrExpected)}'`);
    if (actualCount !== expected) {
      throw new Error(
        `Property '${this.formatPath(pathOrExpected)}': expected count ${expected}, got ${actualCount}.`,
      );
    }
    return this;
  }

  first(fn: (json: AssertableJson) => void): this {
    if (Array.isArray(this.data)) {
      if (this.data.length === 0) {
        throw new Error(`Cannot assert first item of empty array at '${this.basePath}'.`);
      }
      this.etc();
      const child = new AssertableJson(this.data[0], `${this.basePath}.0`);
      fn(child);
      child.interacted();
      return this;
    }
    if (this.data !== null && typeof this.data === "object") {
      const entries = Object.entries(this.data as Record<string, unknown>);
      if (entries.length === 0) {
        throw new Error(`Cannot assert first property of empty object at '${this.basePath}'.`);
      }
      const [firstKey, firstVal] = entries[0]!;
      this.etc();
      const child = new AssertableJson(firstVal, `${this.basePath}.${firstKey}`);
      fn(child);
      child.interacted();
      return this;
    }
    throw new Error(
      `Cannot call .first() on ${describeJsonType(this.data)} at '${this.basePath}'.`,
    );
  }

  each(fn: (json: AssertableJson) => void): this {
    if (Array.isArray(this.data)) {
      for (let i = 0; i < this.data.length; i++) {
        this.interactedKeys.add(String(i));
        const child = new AssertableJson(this.data[i], `${this.basePath}.${i}`);
        fn(child);
        child.interacted();
      }
      return this;
    }
    if (this.data !== null && typeof this.data === "object") {
      for (const [k, v] of Object.entries(this.data as Record<string, unknown>)) {
        this.interactedKeys.add(k);
        const child = new AssertableJson(v, `${this.basePath}.${k}`);
        fn(child);
        child.interacted();
      }
      return this;
    }
    throw new Error(
      `Cannot call .each() on ${describeJsonType(this.data)} at '${this.basePath}'.`,
    );
  }

  etc(): this {
    this.etcCalled = true;
    return this;
  }

  interacted(): this {
    if (this.etcCalled) return this;
    if (this.data === null || typeof this.data !== "object") return this;

    const allKeys = Array.isArray(this.data)
      ? this.data.map((_, i) => String(i))
      : Object.keys(this.data as Record<string, unknown>);

    const remaining = allKeys.filter((k) => !this.interactedKeys.has(k));
    if (remaining.length > 0) {
      throw new Error(
        `Unexpected properties were found at '${this.basePath}': [${remaining.join(", ")}]. Assert them or call .etc() to ignore remaining properties.`,
      );
    }
    return this;
  }
}
