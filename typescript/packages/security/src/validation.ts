import { HttpException, ValidationException, type SeroniRequest } from "@seroni/core";

export type FieldRule<T = unknown> = (
  value: unknown,
  field: string,
  all: Record<string, unknown>,
) => { ok: true; value: T } | { ok: false; message: string };

export const Rules = {
  string(opts?: { min?: number; max?: number; pattern?: RegExp; trim?: boolean }): FieldRule<string> {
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

  email(): FieldRule<string> {
    return (raw, field) => {
      if (typeof raw !== "string" || !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(raw.trim())) {
        return { ok: false, message: `The ${field} field must be a valid email address.` };
      }
      return { ok: true, value: raw.trim().toLowerCase() };
    };
  },

  number(opts?: { min?: number; max?: number; integer?: boolean }): FieldRule<number> {
    return (raw, field) => {
      const n = typeof raw === "number" ? raw : typeof raw === "string" && raw !== "" ? Number(raw) : NaN;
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

  boolean(): FieldRule<boolean> {
    return (raw, field) => {
      if (typeof raw === "boolean") return { ok: true, value: raw };
      if (raw === "true" || raw === "1" || raw === 1) return { ok: true, value: true };
      if (raw === "false" || raw === "0" || raw === 0) return { ok: true, value: false };
      return { ok: false, message: `The ${field} field must be true or false.` };
    };
  },

  oneOf<const T extends readonly string[]>(allowed: T): FieldRule<T[number]> {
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

  optional<T>(inner: FieldRule<T>): FieldRule<T | undefined> {
    return (raw, field, all) => {
      if (raw === undefined || raw === null || raw === "") {
        return { ok: true, value: undefined };
      }
      return inner(raw, field, all);
    };
  },
} as const;

export type ValidationSchema = Record<string, FieldRule<unknown>>;
export type Validated<S extends ValidationSchema> = {
  [K in keyof S]: S[K] extends FieldRule<infer T> ? T : never;
};

export function validate<S extends ValidationSchema>(
  input: Record<string, unknown>,
  schema: S,
): Validated<S> {
  const errors: Record<string, string[]> = {};
  const out: Record<string, unknown> = {};

  for (const [field, rule] of Object.entries(schema)) {
    const res = rule(input[field], field, input);
    if (!res.ok) {
      errors[field] = [res.message];
    } else {
      out[field] = res.value;
    }
  }

  if (Object.keys(errors).length > 0) {
    throw new ValidationException(errors);
  }
  return out as Validated<S>;
}

/**
 * Form request with TypeScript-enforced mandatory `authorize(req)` (zero default-allow!).
 * Runs `authorize(req)` before parsing/validating the payload; throws 403 on false and
 * 422 ValidationException on schema violations.
 */
export interface FormRequestSpec<S extends ValidationSchema> {
  authorize(req: SeroniRequest): boolean | Promise<boolean>;
  rules: S;
}

export function defineFormRequest<S extends ValidationSchema>(spec: FormRequestSpec<S>) {
  return {
    async validate(req: SeroniRequest): Promise<Validated<S>> {
      const allowed = await spec.authorize(req);
      if (!allowed) {
        throw HttpException.forbidden("This action is unauthorized.");
      }
      const raw: Record<string, unknown> = req.isJson()
        ? req.json<Record<string, unknown>>()
        : { ...req.query, ...req.form() };
      return validate(raw, spec.rules);
    },
  };
}
