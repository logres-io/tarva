import { HttpException, ValidationException, type TarvaRequest } from "@tarva/core";
import type { Database, SqlValue } from "@tarva/database";

export type FieldRuleResult<T = unknown> =
  | { ok: true; value: T }
  | { ok: false; message: string };

export type FieldRule<T = unknown> = (
  value: unknown,
  field: string,
  all: Record<string, unknown>,
) => FieldRuleResult<T> | Promise<FieldRuleResult<T>>;

export type SyncFieldRule<T = unknown> = (
  value: unknown,
  field: string,
  all: Record<string, unknown>,
) => FieldRuleResult<T>;

const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i;
const ULID_RE = /^[0-7][0-9A-HJKMNP-TV-Z]{25}$/i;
const IPV4_RE =
  /^(?:(?:25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)\.){3}(?:25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)$/;
const IPV6_RE = /^(?:[0-9a-f]{1,4}:){7}[0-9a-f]{1,4}$|^::1$|^::$/i;
const MAC_RE = /^([0-9a-f]{2}[:-]){5}[0-9a-f]{2}$/i;
const HEX_COLOR_RE = /^#(?:[0-9a-f]{3}|[0-9a-f]{4}|[0-9a-f]{6}|[0-9a-f]{8})$/i;

function isPresent(raw: unknown): boolean {
  if (raw === undefined || raw === null) return false;
  if (typeof raw === "string" && raw.trim() === "") return false;
  if (Array.isArray(raw) && raw.length === 0) return false;
  return true;
}

export const Rules = {
  required<T = unknown>(): SyncFieldRule<T> {
    return (raw, field) =>
      isPresent(raw)
        ? { ok: true, value: raw as T }
        : { ok: false, message: `The ${field} field is required.` };
  },

  string(opts?: { min?: number; max?: number; pattern?: RegExp; trim?: boolean }): SyncFieldRule<string> {
    return (raw, field) => {
      if (typeof raw !== "string") {
        return { ok: false, message: `The ${field} field must be a string.` };
      }
      const val = opts?.trim ? raw.trim() : raw;
      if (val.length === 0) {
        return { ok: false, message: `The ${field} field is required.` };
      }
      if (opts?.min !== undefined && val.length < opts.min) {
        return { ok: false, message: `The ${field} field must be at least ${opts.min} characters.` };
      }
      if (opts?.max !== undefined && val.length > opts.max) {
        return { ok: false, message: `The ${field} field must not exceed ${opts.max} characters.` };
      }
      if (opts?.pattern && !opts.pattern.test(val)) {
        return { ok: false, message: `The ${field} field format is invalid.` };
      }
      return { ok: true, value: val };
    };
  },

  email(): SyncFieldRule<string> {
    return (raw, field) => {
      if (typeof raw !== "string" || !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(raw.trim())) {
        return { ok: false, message: `The ${field} field must be a valid email address.` };
      }
      return { ok: true, value: raw.trim().toLowerCase() };
    };
  },

  number(opts?: { min?: number; max?: number; integer?: boolean }): SyncFieldRule<number> {
    return (raw, field) => {
      const n =
        typeof raw === "number" ? raw : typeof raw === "string" && raw !== "" ? Number(raw) : NaN;
      if (!Number.isFinite(n)) {
        return { ok: false, message: `The ${field} field must be a number.` };
      }
      if (opts?.integer && !Number.isInteger(n)) {
        return { ok: false, message: `The ${field} field must be an integer.` };
      }
      if (opts?.min !== undefined && n < opts.min) {
        return { ok: false, message: `The ${field} field must be at least ${opts.min}.` };
      }
      if (opts?.max !== undefined && n > opts.max) {
        return { ok: false, message: `The ${field} field must not be greater than ${opts.max}.` };
      }
      return { ok: true, value: n };
    };
  },

  between(min: number, max: number): SyncFieldRule<number> {
    return Rules.number({ min, max });
  },

  boolean(): SyncFieldRule<boolean> {
    return (raw, field) => {
      if (typeof raw === "boolean") return { ok: true, value: raw };
      if (raw === "true" || raw === "1" || raw === 1) return { ok: true, value: true };
      if (raw === "false" || raw === "0" || raw === 0) return { ok: true, value: false };
      return { ok: false, message: `The ${field} field must be true or false.` };
    };
  },

  accepted(): SyncFieldRule<true> {
    return (raw, field) => {
      if (raw === true || raw === "yes" || raw === "on" || raw === "1" || raw === 1 || raw === "true") {
        return { ok: true, value: true };
      }
      return { ok: false, message: `The ${field} field must be accepted.` };
    };
  },

  declined(): SyncFieldRule<false> {
    return (raw, field) => {
      if (raw === false || raw === "no" || raw === "off" || raw === "0" || raw === 0 || raw === "false") {
        return { ok: true, value: false };
      }
      return { ok: false, message: `The ${field} field must be declined.` };
    };
  },

  oneOf<const T extends readonly string[]>(allowed: T): SyncFieldRule<T[number]> {
    return (raw, field) => {
      if (typeof raw !== "string" || !allowed.includes(raw)) {
        return {
          ok: false,
          message: `The ${field} field must be one of: ${allowed.join(", ")}.`,
        };
      }
      return { ok: true, value: raw as T[number] };
    };
  },

  notIn(disallowed: readonly string[]): SyncFieldRule<string> {
    return (raw, field) => {
      if (typeof raw !== "string" || disallowed.includes(raw)) {
        return { ok: false, message: `The selected ${field} is invalid.` };
      }
      return { ok: true, value: raw };
    };
  },

  alpha(): SyncFieldRule<string> {
    return Rules.string({ pattern: /^[A-Za-z]+$/ });
  },

  alphaNum(): SyncFieldRule<string> {
    return Rules.string({ pattern: /^[A-Za-z0-9]+$/ });
  },

  alphaDash(): SyncFieldRule<string> {
    return Rules.string({ pattern: /^[A-Za-z0-9_-]+$/ });
  },

  ascii(): SyncFieldRule<string> {
    return Rules.string({ pattern: /^[\x00-\x7F]+$/ });
  },

  lowercase(): SyncFieldRule<string> {
    return (raw, field) => {
      if (typeof raw !== "string" || raw !== raw.toLowerCase()) {
        return { ok: false, message: `The ${field} field must be lowercase.` };
      }
      return { ok: true, value: raw };
    };
  },

  uppercase(): SyncFieldRule<string> {
    return (raw, field) => {
      if (typeof raw !== "string" || raw !== raw.toUpperCase()) {
        return { ok: false, message: `The ${field} field must be uppercase.` };
      }
      return { ok: true, value: raw };
    };
  },

  startsWith(prefixes: readonly string[]): SyncFieldRule<string> {
    return (raw, field) => {
      if (typeof raw !== "string" || !prefixes.some((p) => raw.startsWith(p))) {
        return { ok: false, message: `The ${field} field must start with one of: ${prefixes.join(", ")}.` };
      }
      return { ok: true, value: raw };
    };
  },

  endsWith(suffixes: readonly string[]): SyncFieldRule<string> {
    return (raw, field) => {
      if (typeof raw !== "string" || !suffixes.some((s) => raw.endsWith(s))) {
        return { ok: false, message: `The ${field} field must end with one of: ${suffixes.join(", ")}.` };
      }
      return { ok: true, value: raw };
    };
  },

  doesntStartWith(prefixes: readonly string[]): SyncFieldRule<string> {
    return (raw, field) => {
      if (typeof raw !== "string" || prefixes.some((p) => raw.startsWith(p))) {
        return { ok: false, message: `The ${field} field must not start with: ${prefixes.join(", ")}.` };
      }
      return { ok: true, value: raw };
    };
  },

  doesntEndWith(suffixes: readonly string[]): SyncFieldRule<string> {
    return (raw, field) => {
      if (typeof raw !== "string" || suffixes.some((s) => raw.endsWith(s))) {
        return { ok: false, message: `The ${field} field must not end with: ${suffixes.join(", ")}.` };
      }
      return { ok: true, value: raw };
    };
  },

  url(schemes: readonly string[] = ["http", "https"]): SyncFieldRule<string> {
    return (raw, field) => {
      if (typeof raw !== "string") {
        return { ok: false, message: `The ${field} field must be a valid URL.` };
      }
      try {
        const u = new URL(raw);
        const proto = u.protocol.replace(/:$/, "").toLowerCase();
        if (!schemes.includes(proto)) {
          return { ok: false, message: `The ${field} field must use one of: ${schemes.join(", ")}.` };
        }
        return { ok: true, value: raw };
      } catch {
        return { ok: false, message: `The ${field} field must be a valid URL.` };
      }
    };
  },

  uuid(): SyncFieldRule<string> {
    return (raw, field) =>
      typeof raw === "string" && UUID_RE.test(raw)
        ? { ok: true, value: raw }
        : { ok: false, message: `The ${field} field must be a valid UUID.` };
  },

  ulid(): SyncFieldRule<string> {
    return (raw, field) =>
      typeof raw === "string" && ULID_RE.test(raw)
        ? { ok: true, value: raw }
        : { ok: false, message: `The ${field} field must be a valid ULID.` };
  },

  ipv4(): SyncFieldRule<string> {
    return (raw, field) =>
      typeof raw === "string" && IPV4_RE.test(raw)
        ? { ok: true, value: raw }
        : { ok: false, message: `The ${field} field must be a valid IPv4 address.` };
  },

  ipv6(): SyncFieldRule<string> {
    return (raw, field) =>
      typeof raw === "string" && IPV6_RE.test(raw)
        ? { ok: true, value: raw }
        : { ok: false, message: `The ${field} field must be a valid IPv6 address.` };
  },

  ip(): SyncFieldRule<string> {
    return (raw, field) =>
      typeof raw === "string" && (IPV4_RE.test(raw) || IPV6_RE.test(raw))
        ? { ok: true, value: raw }
        : { ok: false, message: `The ${field} field must be a valid IP address.` };
  },

  macAddress(): SyncFieldRule<string> {
    return (raw, field) =>
      typeof raw === "string" && MAC_RE.test(raw)
        ? { ok: true, value: raw }
        : { ok: false, message: `The ${field} field must be a valid MAC address.` };
  },

  hexColor(): SyncFieldRule<string> {
    return (raw, field) =>
      typeof raw === "string" && HEX_COLOR_RE.test(raw)
        ? { ok: true, value: raw }
        : { ok: false, message: `The ${field} field must be a valid hexadecimal color.` };
  },

  json(): SyncFieldRule<string> {
    return (raw, field) => {
      if (typeof raw !== "string") {
        return { ok: false, message: `The ${field} field must be a valid JSON string.` };
      }
      try {
        JSON.parse(raw);
        return { ok: true, value: raw };
      } catch {
        return { ok: false, message: `The ${field} field must be a valid JSON string.` };
      }
    };
  },

  base64(): SyncFieldRule<string> {
    return (raw, field) => {
      if (typeof raw !== "string" || raw.length === 0 || raw.length % 4 !== 0 || !/^[A-Za-z0-9+/]+={0,2}$/.test(raw)) {
        return { ok: false, message: `The ${field} field must be valid base64.` };
      }
      return { ok: true, value: raw };
    };
  },

  timezone(): SyncFieldRule<string> {
    return (raw, field) => {
      if (typeof raw !== "string") {
        return { ok: false, message: `The ${field} field must be a valid timezone.` };
      }
      try {
        Intl.DateTimeFormat(undefined, { timeZone: raw });
        return { ok: true, value: raw };
      } catch {
        return { ok: false, message: `The ${field} field must be a valid timezone.` };
      }
    };
  },

  date(opts?: { after?: Date | string; before?: Date | string }): SyncFieldRule<Date> {
    return (raw, field) => {
      const parsed = raw instanceof Date ? raw : typeof raw === "string" || typeof raw === "number" ? new Date(raw) : null;
      if (!parsed || Number.isNaN(parsed.getTime())) {
        return { ok: false, message: `The ${field} field must be a valid date.` };
      }
      if (opts?.after !== undefined) {
        const afterDate = opts.after instanceof Date ? opts.after : new Date(opts.after);
        if (parsed.getTime() <= afterDate.getTime()) {
          return { ok: false, message: `The ${field} field must be a date after ${afterDate.toISOString()}.` };
        }
      }
      if (opts?.before !== undefined) {
        const beforeDate = opts.before instanceof Date ? opts.before : new Date(opts.before);
        if (parsed.getTime() >= beforeDate.getTime()) {
          return { ok: false, message: `The ${field} field must be a date before ${beforeDate.toISOString()}.` };
        }
      }
      return { ok: true, value: parsed };
    };
  },

  digits(length: number): SyncFieldRule<string> {
    return (raw, field) => {
      const s = String(raw ?? "");
      if (!/^\d+$/.test(s) || s.length !== length) {
        return { ok: false, message: `The ${field} field must be ${length} digits.` };
      }
      return { ok: true, value: s };
    };
  },

  digitsBetween(min: number, max: number): SyncFieldRule<string> {
    return (raw, field) => {
      const s = String(raw ?? "");
      if (!/^\d+$/.test(s) || s.length < min || s.length > max) {
        return { ok: false, message: `The ${field} field must be between ${min} and ${max} digits.` };
      }
      return { ok: true, value: s };
    };
  },

  confirmed(confirmationField?: string): SyncFieldRule<string> {
    return (raw, field, all) => {
      const confirmKey = confirmationField ?? `${field}_confirmation`;
      if (typeof raw !== "string" || raw.length === 0 || raw !== all[confirmKey]) {
        return { ok: false, message: `The ${field} field confirmation does not match.` };
      }
      return { ok: true, value: raw };
    };
  },

  same(otherField: string): SyncFieldRule<unknown> {
    return (raw, field, all) =>
      raw === all[otherField]
        ? { ok: true, value: raw }
        : { ok: false, message: `The ${field} field must match ${otherField}.` };
  },

  different(otherField: string): SyncFieldRule<unknown> {
    return (raw, field, all) =>
      raw !== all[otherField]
        ? { ok: true, value: raw }
        : { ok: false, message: `The ${field} field and ${otherField} must be different.` };
  },

  array<T>(itemRule?: SyncFieldRule<T>, opts?: { min?: number; max?: number }): SyncFieldRule<T[]> {
    return (raw, field, all) => {
      if (!Array.isArray(raw)) {
        return { ok: false, message: `The ${field} field must be an array.` };
      }
      if (opts?.min !== undefined && raw.length < opts.min) {
        return { ok: false, message: `The ${field} field must have at least ${opts.min} items.` };
      }
      if (opts?.max !== undefined && raw.length > opts.max) {
        return { ok: false, message: `The ${field} field must not have more than ${opts.max} items.` };
      }
      if (!itemRule) return { ok: true, value: raw as T[] };
      const out: T[] = [];
      for (let i = 0; i < raw.length; i++) {
        const res = itemRule(raw[i], `${field}.${i}`, all);
        if (!res.ok) return res;
        out.push(res.value);
      }
      return { ok: true, value: out };
    };
  },

  prohibited(): SyncFieldRule<undefined> {
    return (raw, field) =>
      isPresent(raw)
        ? { ok: false, message: `The ${field} field is prohibited.` }
        : { ok: true, value: undefined };
  },

  requiredIf<T>(
    otherField: string,
    expectedValue: unknown,
    inner: SyncFieldRule<T>,
  ): SyncFieldRule<T | undefined> {
    return (raw, field, all) => {
      if (all[otherField] === expectedValue) {
        if (!isPresent(raw)) {
          return {
            ok: false,
            message: `The ${field} field is required when ${otherField} is ${String(expectedValue)}.`,
          };
        }
        return inner(raw, field, all);
      }
      if (!isPresent(raw)) return { ok: true, value: undefined };
      return inner(raw, field, all);
    };
  },

  requiredWith<T>(
    otherFields: readonly string[],
    inner: SyncFieldRule<T>,
  ): SyncFieldRule<T | undefined> {
    return (raw, field, all) => {
      const triggered = otherFields.some((f) => isPresent(all[f]));
      if (triggered && !isPresent(raw)) {
        return {
          ok: false,
          message: `The ${field} field is required when ${otherFields.join(" / ")} is present.`,
        };
      }
      if (!isPresent(raw)) return { ok: true, value: undefined };
      return inner(raw, field, all);
    };
  },

  optional<T>(inner: FieldRule<T>): FieldRule<T | undefined> {
    return (raw, field, all) => {
      if (raw === undefined || raw === null || raw === "") {
        return { ok: true, value: undefined };
      }
      return inner(raw, field, all);
    };
  },

  nullable<T>(inner: FieldRule<T>): FieldRule<T | null> {
    return (raw, field, all) => {
      if (raw === null) return { ok: true, value: null };
      return inner(raw, field, all);
    };
  },

  transform<I, O>(inner: SyncFieldRule<I>, fn: (value: I) => O): SyncFieldRule<O> {
    return (raw, field, all) => {
      const res = inner(raw, field, all);
      if (!res.ok) return res;
      return { ok: true, value: fn(res.value) };
    };
  },

  pipe<T>(...rules: readonly FieldRule<unknown>[]): FieldRule<T> {
    return async (raw, field, all) => {
      let cur = raw;
      for (const rule of rules) {
        const res = await rule(cur, field, all);
        if (!res.ok) return res;
        cur = res.value;
      }
      return { ok: true, value: cur as T };
    };
  },

  /** Database uniqueness check (`ModelRules.unique` equivalent). */
  unique(
    db: Database,
    table: string,
    column?: string,
    opts?: { ignoreId?: SqlValue; idColumn?: string },
  ): FieldRule<string> {
    return async (raw, field) => {
      if (typeof raw !== "string" && typeof raw !== "number") {
        return { ok: false, message: `The ${field} field is invalid.` };
      }
      const col = column ?? field;
      let q = db.table(table).where(col, raw as SqlValue);
      if (opts?.ignoreId !== undefined) {
        q = q.where(opts.idColumn ?? "id", "!=", opts.ignoreId);
      }
      if (await q.exists()) {
        return { ok: false, message: `The ${field} has already been taken.` };
      }
      return { ok: true, value: String(raw) };
    };
  },

  /** Database existence check (`ModelRules.exists` equivalent). */
  exists(db: Database, table: string, column = "id"): FieldRule<SqlValue> {
    return async (raw, field) => {
      if (raw === undefined || raw === null || raw === "") {
        return { ok: false, message: `The selected ${field} is invalid.` };
      }
      const found = await db.table(table).where(column, raw as SqlValue).exists();
      if (!found) {
        return { ok: false, message: `The selected ${field} is invalid.` };
      }
      return { ok: true, value: raw as SqlValue };
    };
  },
} as const;

export type ValidationSchema = Record<string, FieldRule<unknown>>;
export type SyncValidationSchema = Record<string, SyncFieldRule<unknown>>;

export type Validated<S extends ValidationSchema> = {
  [K in keyof S]: S[K] extends FieldRule<infer T> ? T : never;
};

export interface ValidateOptions {
  readonly messages?: Record<string, string>;
  readonly attributes?: Record<string, string>;
  readonly errorBag?: string;
}

function formatErrorMessage(
  field: string,
  defaultMessage: string,
  opts?: ValidateOptions,
): string {
  if (opts?.messages?.[field]) {
    return opts.messages[field]!;
  }
  const alias = opts?.attributes?.[field];
  return alias ? defaultMessage.replaceAll(field, alias) : defaultMessage;
}

export function validate<S extends SyncValidationSchema>(
  input: Record<string, unknown>,
  schema: S,
  opts?: ValidateOptions,
): Validated<S> {
  const errors: Record<string, string[]> = {};
  const out: Record<string, unknown> = {};

  for (const [field, rule] of Object.entries(schema)) {
    const res = rule(input[field], field, input);
    if (!res.ok) {
      errors[field] = [formatErrorMessage(field, res.message, opts)];
    } else {
      out[field] = res.value;
    }
  }

  if (Object.keys(errors).length > 0) {
    throw new ValidationException(errors, undefined, opts?.errorBag);
  }
  return out as Validated<S>;
}

export async function validateAsync<S extends ValidationSchema>(
  input: Record<string, unknown>,
  schema: S,
  opts?: ValidateOptions,
): Promise<Validated<S>> {
  const errors: Record<string, string[]> = {};
  const out: Record<string, unknown> = {};

  for (const [field, rule] of Object.entries(schema)) {
    const res = await rule(input[field], field, input);
    if (!res.ok) {
      errors[field] = [formatErrorMessage(field, res.message, opts)];
    } else {
      out[field] = res.value;
    }
  }

  if (Object.keys(errors).length > 0) {
    throw new ValidationException(errors, undefined, opts?.errorBag);
  }
  return out as Validated<S>;
}

/**
 * Form request with TypeScript-enforced mandatory `authorize(req)` (zero default-allow!).
 * Supports both synchronous and async rules (e.g. `Rules.unique` / `Rules.exists`),
 * custom `messages`, `attributes`, and named `errorBag`.
 */
export interface FormRequestSpec<S extends ValidationSchema> {
  authorize(req: TarvaRequest): boolean | Promise<boolean>;
  rules: S;
  readonly messages?: Record<string, string>;
  readonly attributes?: Record<string, string>;
  readonly errorBag?: string;
}

export function defineFormRequest<S extends ValidationSchema>(spec: FormRequestSpec<S>) {
  return {
    readonlyErrorBag: spec.errorBag ?? "default",
    async validate(req: TarvaRequest): Promise<Validated<S>> {
      const allowed = await spec.authorize(req);
      if (!allowed) {
        throw HttpException.forbidden("This action is unauthorized.");
      }
      const queryInput: Record<string, unknown> = {};
      for (const [key, values] of req.queryMap()) {
        queryInput[key] = values.length > 1 ? [...values] : values[0];
      }
      const raw: Record<string, unknown> = req.isJson()
        ? { ...queryInput, ...req.json<Record<string, unknown>>() }
        : { ...queryInput, ...req.form() };
      return validateAsync(raw, spec.rules, {
        messages: spec.messages,
        attributes: spec.attributes,
        errorBag: spec.errorBag,
      });
    },
  };
}
