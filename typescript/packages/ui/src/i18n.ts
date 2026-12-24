import { AsyncLocalStorage } from "node:async_hooks";
import { readFileSync } from "node:fs";
import path from "node:path";
import type { TarvaRequest } from "@tarvajs/core";
import { UI_ASSETS_DIR } from "./assets.js";

export type MessageDict = Readonly<Record<string, string>>;

const bundleCache = new Map<string, MessageDict>();

function loadBuiltin(locale: string): MessageDict | undefined {
  const cached = bundleCache.get(locale);
  if (cached) return cached;
  try {
    const file = path.join(UI_ASSETS_DIR, "messages", `${locale}.json`);
    const dict = JSON.parse(readFileSync(file, "utf8")) as MessageDict;
    bundleCache.set(locale, dict);
    return dict;
  } catch {
    return undefined;
  }
}

const CURRENT = new AsyncLocalStorage<Messages>();

export class Messages {
  /** The messages that {@link Messages.using} set for the running code, or the English ones. */
  static current(): Messages {
    return CURRENT.getStore() ?? (english ??= new MessageBundle().forLocale("en"));
  }

  /** Runs `fn` with these messages, which `UiKit` components then use. */
  static using<T>(messages: Messages, fn: () => T): T {
    return CURRENT.run(messages, fn);
  }

  constructor(
    readonly locale: string,
    private readonly primary: MessageDict,
    private readonly fallback: MessageDict,
  ) {}

  t(key: string, params: Record<string, string | number> = {}): string {
    let template = this.primary[key] ?? this.fallback[key] ?? key;
    for (const [k, v] of Object.entries(params)) {
      template = template.replaceAll(`{${k}}`, () => String(v));
    }
    return template;
  }

  has(key: string): boolean {
    return key in this.primary || key in this.fallback;
  }
}

let english: Messages | undefined;

export class MessageBundle {
  private readonly custom = new Map<string, Record<string, string>>();

  addLocale(locale: string, entries: MessageDict): this {
    const existing = this.custom.get(locale) ?? {};
    this.custom.set(locale, { ...existing, ...entries });
    return this;
  }

  forLocale(locale: string): Messages {
    const norm = locale.toLowerCase().split("-")[0] ?? "en";
    const enBase = { ...(loadBuiltin("en") ?? {}), ...(this.custom.get("en") ?? {}) };
    if (norm === "en") return new Messages("en", enBase, enBase);
    const localBase = { ...(loadBuiltin(norm) ?? {}), ...(this.custom.get(norm) ?? {}) };
    return new Messages(norm, localBase, enBase);
  }
}

export const LocaleResolver = {
  resolve(req: TarvaRequest, supported: readonly string[] = ["en", "af"]): string {
    const explicit = req.query("lang") ?? req.cookie("tarva_locale");
    if (explicit && supported.includes(explicit.toLowerCase())) {
      return explicit.toLowerCase();
    }
    const accept = req.header("accept-language") ?? "";
    for (const part of accept.split(",")) {
      const code = part.split(";")[0]?.trim().toLowerCase().split("-")[0];
      if (code && supported.includes(code)) return code;
    }
    return supported[0] ?? "en";
  },
} as const;
