export class ConfigError extends Error {
  constructor(message: string) {
    super(message);
    this.name = "ConfigError";
  }
}

export class Env {
  private readonly values: ReadonlyMap<string, string>;

  private constructor(values: Map<string, string>) {
    this.values = values;
  }

  static of(entries: Record<string, string | undefined>): Env {
    const map = new Map<string, string>();
    for (const [k, v] of Object.entries(entries)) {
      if (v !== undefined) {
        map.set(k, v);
      }
    }
    return new Env(map);
  }

  static system(): Env {
    return Env.of(process.env);
  }

  static parseDotEnv(content: string): Env {
    const map = new Map<string, string>();
    const lines = content.split(/\r?\n/);
    for (let i = 0; i < lines.length; i++) {
      const line = (lines[i] ?? "").trim();
      if (!line || line.startsWith("#")) continue;
      const cleaned = line.startsWith("export ") ? line.slice(7).trim() : line;
      const eq = cleaned.indexOf("=");
      if (eq <= 0) continue;
      const key = cleaned.slice(0, eq).trim();
      let val = cleaned.slice(eq + 1).trim();
      // A quoted value may run over several lines, such as a PEM key.
      const quote = val[0];
      if ((quote === '"' || quote === "'") && !val.includes(quote, 1)) {
        const end = lines.findIndex((next, at) => at > i && next.includes(quote));
        if (end > 0) {
          const last = lines[end] ?? "";
          const middle = lines.slice(i + 1, end);
          val = [val, ...middle, last.slice(0, last.indexOf(quote) + 1)].join("\n");
          i = end;
        }
      }
      if (
        (val.startsWith('"') && val.endsWith('"')) ||
        (val.startsWith("'") && val.endsWith("'"))
      ) {
        val = val.slice(1, -1);
      }
      map.set(key, val);
    }
    return new Env(map);
  }

  get(key: string): string | undefined {
    return this.values.get(key);
  }

  has(key: string): boolean {
    return this.values.has(key);
  }

  entries(): ReadonlyMap<string, string> {
    return this.values;
  }
}

export class Config {
  constructor(private readonly env: Env) {}

  string(key: string, fallback = ""): string {
    const v = this.env.get(key);
    return v === undefined || v === "" ? fallback : v;
  }

  require(key: string): string {
    const v = this.env.get(key);
    if (v === undefined || v === "") {
      throw new ConfigError(`${key} must be set`);
    }
    return v;
  }

  int(key: string, fallback: number): number {
    const v = this.env.get(key);
    if (v === undefined || v === "") return fallback;
    const n = Number.parseInt(v, 10);
    if (Number.isNaN(n)) {
      throw new ConfigError(`${key} must be an integer, got '${v}'`);
    }
    return n;
  }

  bool(key: string, fallback: boolean): boolean {
    const v = this.env.get(key);
    if (v === undefined || v === "") return fallback;
    const lower = v.toLowerCase();
    if (lower === "true" || lower === "1" || lower === "yes") return true;
    if (lower === "false" || lower === "0" || lower === "no") return false;
    throw new ConfigError(`${key} must be a boolean, got '${v}'`);
  }
}
