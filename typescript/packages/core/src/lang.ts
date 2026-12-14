import { AsyncLocalStorage } from "node:async_hooks";
import type { Middleware } from "./http/types.js";

const LOCALE_KEY = Symbol.for("seroni.core.localeStorage");
const g = globalThis as Record<symbol, AsyncLocalStorage<string> | undefined>;
const LOCALE_STORAGE: AsyncLocalStorage<string> = (g[LOCALE_KEY] ??= new AsyncLocalStorage<string>());

export type TranslationCatalog = Record<string, string | Record<string, string>>;

function flattenCatalog(catalog: TranslationCatalog, prefix = ""): Record<string, string> {
  const out: Record<string, string> = {};
  for (const [k, v] of Object.entries(catalog)) {
    const key = prefix ? `${prefix}.${k}` : k;
    if (typeof v === "string") {
      out[key] = v;
    } else if (v && typeof v === "object") {
      Object.assign(out, flattenCatalog(v, key));
    }
  }
  return out;
}

function applyReplacements(template: string, replace?: Record<string, string | number>): string {
  if (!replace) return template;
  let result = template;
  for (const [key, rawVal] of Object.entries(replace)) {
    const val = String(rawVal);
    const capitalized = val.length > 0 ? val[0]!.toUpperCase() + val.slice(1) : val;
    const upper = val.toUpperCase();
    result = result
      .replaceAll(`:${key.toUpperCase()}`, upper)
      .replaceAll(`:${key[0]!.toUpperCase()}${key.slice(1)}`, capitalized)
      .replaceAll(`:${key}`, val);
  }
  return result;
}

function selectPluralSegment(template: string, count: number): string {
  const parts = template.split("|");
  for (const part of parts) {
    const exact = part.match(/^\{(-?\d+)\}\s*(.*)$/);
    if (exact && Number(exact[1]) === count) {
      return exact[2]!;
    }
    const range = part.match(/^\[(-?\d+|\*),(-?\d+|\*)\]\s*(.*)$/);
    if (range) {
      const min = range[1] === "*" ? -Infinity : Number(range[1]);
      const max = range[2] === "*" ? Infinity : Number(range[2]);
      if (count >= min && count <= max) {
        return range[3]!;
      }
    }
  }
  const stripped = parts.map((p) => p.replace(/^(\{-?\d+\}|\[[^\]]+\])\s*/, ""));
  if (stripped.length === 1) return stripped[0]!;
  return count === 1 ? stripped[0]! : stripped[1]!;
}

/**
 * Laravel-compatible localisation & pluralization translator with fallback locales
 * and AsyncLocalStorage per-request locale scoping.
 */
export class Translator {
  private readonly catalogs = new Map<string, Record<string, string>>();

  constructor(
    private defaultLocale = "en",
    private readonly fallbackLocale = "en",
  ) {}

  addMessages(locale: string, messages: TranslationCatalog): this {
    const existing = this.catalogs.get(locale) ?? {};
    this.catalogs.set(locale, { ...existing, ...flattenCatalog(messages) });
    return this;
  }

  getLocale(): string {
    return LOCALE_STORAGE.getStore() ?? this.defaultLocale;
  }

  setDefaultLocale(locale: string): void {
    this.defaultLocale = locale;
  }

  withLocale<T>(locale: string, fn: () => T): T {
    return LOCALE_STORAGE.run(locale, fn);
  }

  has(key: string, locale = this.getLocale()): boolean {
    return (
      this.catalogs.get(locale)?.[key] !== undefined ||
      this.catalogs.get(this.fallbackLocale)?.[key] !== undefined
    );
  }

  get(
    key: string,
    replace?: Record<string, string | number>,
    locale = this.getLocale(),
  ): string {
    const raw =
      this.catalogs.get(locale)?.[key] ??
      this.catalogs.get(this.fallbackLocale)?.[key] ??
      key;
    return applyReplacements(raw, replace);
  }

  choice(
    key: string,
    count: number,
    replace?: Record<string, string | number>,
    locale = this.getLocale(),
  ): string {
    const raw =
      this.catalogs.get(locale)?.[key] ??
      this.catalogs.get(this.fallbackLocale)?.[key] ??
      key;
    const picked = selectPluralSegment(raw, count);
    return applyReplacements(picked, { count, ...replace });
  }
}

/**
 * Middleware that resolves the request locale from `?lang=`, `Accept-Language`, or a custom resolver
 * and binds it for the duration of the request via `AsyncLocalStorage`.
 */
export function setLocale(
  translator: Translator,
  opts?: {
    readonly supported?: readonly string[];
    readonly queryParam?: string;
  },
): Middleware {
  const supported = opts?.supported;
  const queryParam = opts?.queryParam ?? "lang";

  const matchLocale = (candidate: string | undefined): string | undefined => {
    if (!candidate) return undefined;
    const clean = candidate.trim().toLowerCase();
    if (!supported) return clean;
    if (supported.includes(clean)) return clean;
    const base = clean.split("-")[0];
    return base && supported.includes(base) ? base : undefined;
  };

  return (req, next) => {
    let chosen = matchLocale(req.query(queryParam));
    if (!chosen) {
      const accept = req.header("accept-language");
      if (accept) {
        for (const entry of accept.split(",")) {
          const lang = entry.split(";")[0];
          chosen = matchLocale(lang);
          if (chosen) break;
        }
      }
    }
    if (!chosen) return next(req);
    return translator.withLocale(chosen, () => next(req));
  };
}
