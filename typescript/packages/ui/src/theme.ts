import { readFileSync } from "node:fs";
import path from "node:path";
import type { SeroniRequest } from "@seroni/core";
import { UI_ASSETS_DIR } from "./assets.js";

export interface DesignToken {
  readonly name: string;
  readonly kind: string;
  readonly group: string;
}

interface TokensManifest {
  readonly tokens: readonly DesignToken[];
}

let cachedTokens: readonly DesignToken[] | undefined;

export const ThemeTokens = {
  all(): readonly DesignToken[] {
    if (!cachedTokens) {
      const raw = readFileSync(path.join(UI_ASSETS_DIR, "theme", "tokens.json"), "utf8");
      const parsed = JSON.parse(raw) as TokensManifest;
      cachedTokens = parsed.tokens;
    }
    return cachedTokens;
  },

  isValid(name: string): boolean {
    return ThemeTokens.all().some((t) => t.name === name);
  },
} as const;

const SAFE_CSS_VALUE = /^[#a-zA-Z0-9(),.%\s/+_-]+$/;

/**
 * Validated light/dark CSS custom property overrides checked against `tokens.json`.
 * Rejects unknown token names and any CSS injection characters (`;`, `{`, `}`, `<`, `>`).
 */
export class ThemeValues {
  constructor(
    readonly light: Readonly<Record<string, string>> = {},
    readonly dark: Readonly<Record<string, string>> = {},
  ) {
    for (const [k, v] of [...Object.entries(light), ...Object.entries(dark)]) {
      if (!ThemeTokens.isValid(k)) {
        throw new Error(`Unknown Seroni design token: "${k}"`);
      }
      if (!SAFE_CSS_VALUE.test(v)) {
        throw new Error(`Unsafe CSS value for token "${k}": "${v}"`);
      }
    }
  }

  toCss(): string {
    const parts: string[] = [];
    const lightEntries = Object.entries(this.light);
    if (lightEntries.length > 0) {
      parts.push(`:root { ${lightEntries.map(([k, v]) => `${k}: ${v};`).join(" ")} }`);
    }
    const darkEntries = Object.entries(this.dark);
    if (darkEntries.length > 0) {
      parts.push(`.dark { ${darkEntries.map(([k, v]) => `${k}: ${v};`).join(" ")} }`);
    }
    return parts.join("\n");
  }
}

export type ThemeMode = "light" | "dark" | "system";

export const ClientTheme = {
  cookieName: "seroni_theme",

  resolve(req: SeroniRequest): ThemeMode {
    const val = (req.query("theme") ?? req.cookie(ClientTheme.cookieName) ?? "system").toLowerCase();
    if (val === "light" || val === "dark" || val === "system") return val;
    return "system";
  },

  htmlClass(mode: ThemeMode): string {
    return mode === "dark" ? "dark" : "";
  },
} as const;
