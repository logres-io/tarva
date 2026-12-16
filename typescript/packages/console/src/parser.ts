export type CommandOptionType = "boolean" | "string" | "number" | "string[]";

export interface CommandOptionDef {
  /** Long option name without leading `--` (e.g. `"force"`, `"max-jobs"`). */
  readonly name: string;
  /** Optional single-letter short alias without `-` (e.g. `"f"`). */
  readonly alias?: string;
  /** Option value type (default: `"string"`). */
  readonly type?: CommandOptionType;
  /** Human-readable description shown in `--help`. */
  readonly description?: string;
  /** Default value when option is not provided on the command line. */
  readonly default?: boolean | string | number | readonly string[];
  /** For `"string[]"` options, also split values on commas (default: `true`). */
  readonly splitComma?: boolean;
}

export interface CommandArgumentDef {
  readonly name: string;
  readonly description?: string;
  readonly required?: boolean;
}

export interface ParsedCommandInput {
  readonly args: readonly string[];
  readonly options: Readonly<Record<string, boolean | string | number | readonly string[] | undefined>>;
  readonly helpRequested: boolean;
}

export class OptionParseError extends Error {
  constructor(message: string) {
    super(message);
    this.name = "OptionParseError";
  }
}

/** Splits a shell-style command string (respecting single and double quotes) into argv tokens. */
export function tokenizeCommandLine(input: string): string[] {
  const tokens: string[] = [];
  let current = "";
  let quote: "'" | '"' | undefined;
  let inToken = false;

  for (let i = 0; i < input.length; i++) {
    const ch = input[i]!;
    if (quote) {
      if (ch === "\\" && quote === '"' && i + 1 < input.length) {
        current += input[i + 1]!;
        i += 1;
        continue;
      }
      if (ch === quote) {
        quote = undefined;
      } else {
        current += ch;
      }
      continue;
    }

    if (ch === "'" || ch === '"') {
      quote = ch;
      inToken = true;
      continue;
    }

    if (/\s/.test(ch)) {
      if (inToken) {
        tokens.push(current);
        current = "";
        inToken = false;
      }
      continue;
    }

    if (ch === "\\" && i + 1 < input.length) {
      current += input[i + 1]!;
      i += 1;
      inToken = true;
      continue;
    }

    current += ch;
    inToken = true;
  }

  if (inToken) {
    tokens.push(current);
  }
  return tokens;
}

/** Parses command-specific arguments and flags against declared `CommandOptionDef` specs. */
export function parseCommandArgs(
  argv: readonly string[],
  optionDefs: readonly CommandOptionDef[] = [],
): ParsedCommandInput {
  const byLong = new Map<string, CommandOptionDef>();
  const byAlias = new Map<string, CommandOptionDef>();
  const values: Record<string, boolean | string | number | string[] | undefined> = {};

  for (const def of optionDefs) {
    byLong.set(def.name, def);
    if (def.alias) byAlias.set(def.alias, def);
    if (def.default !== undefined) {
      values[def.name] = Array.isArray(def.default) ? [...def.default] : (def.default as boolean | string | number);
    } else if (def.type === "boolean") {
      values[def.name] = false;
    } else if (def.type === "string[]") {
      values[def.name] = [];
    }
  }

  const args: string[] = [];
  let helpRequested = false;
  let positionalOnly = false;

  const assignOption = (def: CommandOptionDef, rawValue: string | undefined, token: string): void => {
    const type = def.type ?? "string";
    if (type === "boolean") {
      if (rawValue === undefined) {
        values[def.name] = true;
      } else {
        const lower = rawValue.toLowerCase();
        if (lower === "true" || lower === "1" || lower === "yes") {
          values[def.name] = true;
        } else if (lower === "false" || lower === "0" || lower === "no") {
          values[def.name] = false;
        } else {
          throw new OptionParseError(`Invalid boolean value "${rawValue}" for option ${token}.`);
        }
      }
      return;
    }

    if (rawValue === undefined) {
      throw new OptionParseError(`Option ${token} requires a value.`);
    }

    if (type === "number") {
      const n = Number(rawValue);
      if (!Number.isFinite(n)) {
        throw new OptionParseError(`Option ${token} expects a numeric value, got "${rawValue}".`);
      }
      values[def.name] = n;
      return;
    }

    if (type === "string[]") {
      const existing = (values[def.name] as string[] | undefined) ?? [];
      const splitComma = def.splitComma !== false;
      if (splitComma) {
        for (const piece of rawValue.split(",")) {
          const trimmed = piece.trim();
          if (trimmed.length > 0) existing.push(trimmed);
        }
      } else if (rawValue.length > 0) {
        existing.push(rawValue);
      }
      values[def.name] = existing;
      return;
    }

    values[def.name] = rawValue;
  };

  for (let i = 0; i < argv.length; i++) {
    const tok = argv[i]!;

    if (positionalOnly) {
      args.push(tok);
      continue;
    }

    if (tok === "--") {
      positionalOnly = true;
      continue;
    }

    if (tok === "--help" || tok === "-h") {
      helpRequested = true;
      continue;
    }

    if (tok.startsWith("--")) {
      const body = tok.slice(2);
      const eqIdx = body.indexOf("=");
      const name = eqIdx >= 0 ? body.slice(0, eqIdx) : body;
      const inlineVal = eqIdx >= 0 ? body.slice(eqIdx + 1) : undefined;

      if (name.startsWith("no-") && !byLong.has(name)) {
        const positive = name.slice(3);
        const negDef = byLong.get(positive);
        if (negDef && (negDef.type ?? "string") === "boolean") {
          values[negDef.name] = false;
          continue;
        }
      }

      const def = byLong.get(name);
      if (!def) {
        throw new OptionParseError(`Unknown option "--${name}".`);
      }

      const type = def.type ?? "string";
      if (type === "boolean") {
        assignOption(def, inlineVal, `--${name}`);
      } else if (inlineVal !== undefined) {
        assignOption(def, inlineVal, `--${name}`);
      } else {
        const nextVal = argv[i + 1];
        if (nextVal === undefined) {
          throw new OptionParseError(`Option "--${name}" requires a value.`);
        }
        i += 1;
        assignOption(def, nextVal, `--${name}`);
      }
      continue;
    }

    if (tok.startsWith("-") && tok.length > 1) {
      const short = tok.slice(1);
      const eqIdx = short.indexOf("=");
      const alias = eqIdx >= 0 ? short.slice(0, eqIdx) : short;
      const inlineVal = eqIdx >= 0 ? short.slice(eqIdx + 1) : undefined;

      const def = byAlias.get(alias);
      if (!def) {
        throw new OptionParseError(`Unknown option "-${alias}".`);
      }
      const type = def.type ?? "string";
      if (type === "boolean") {
        assignOption(def, inlineVal, `-${alias}`);
      } else if (inlineVal !== undefined) {
        assignOption(def, inlineVal, `-${alias}`);
      } else {
        const nextVal = argv[i + 1];
        if (nextVal === undefined) {
          throw new OptionParseError(`Option "-${alias}" requires a value.`);
        }
        i += 1;
        assignOption(def, nextVal, `-${alias}`);
      }
      continue;
    }

    args.push(tok);
  }

  return { args, options: values, helpRequested };
}
