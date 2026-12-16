/** Minimal output sink compatible with `process.stdout`, `process.stderr`, and in-memory buffers. */
export interface ConsoleWriter {
  write(chunk: string): unknown;
  readonly isTTY?: boolean;
}

/** In-memory writer used by `TestConsole` to capture command stdout/stderr cleanly. */
export class BufferedWriter implements ConsoleWriter {
  private readonly chunks: string[] = [];
  readonly isTTY = false;

  write(chunk: string): void {
    this.chunks.push(chunk);
  }

  toString(): string {
    return this.chunks.join("");
  }

  clear(): void {
    this.chunks.length = 0;
  }
}

const ANSI_RESET = "\x1b[0m";
const ANSI_BOLD = "\x1b[1m";
const ANSI_DIM = "\x1b[2m";
const ANSI_RED = "\x1b[31m";
const ANSI_GREEN = "\x1b[32m";
const ANSI_YELLOW = "\x1b[33m";
const ANSI_CYAN = "\x1b[36m";

/** Strips ANSI SGR escape sequences from a string. */
export function stripAnsi(text: string): string {
  return text.replace(/\x1b\[[0-9;]*m/g, "");
}

/**
 * ANSI-safe output helper for Tarva console commands.
 * Automatically disables ANSI escape codes when writing to non-TTY streams or when `NO_COLOR` is set.
 */
export class ConsoleOutput {
  readonly ansi: boolean;

  constructor(
    readonly stdout: ConsoleWriter = process.stdout,
    readonly stderr: ConsoleWriter = process.stderr,
    ansi?: boolean,
  ) {
    const envNoColor = Boolean(process.env["NO_COLOR"]);
    this.ansi = ansi ?? (Boolean(stdout.isTTY) && !envNoColor);
  }

  private style(code: string, text: string): string {
    return this.ansi ? `${code}${text}${ANSI_RESET}` : text;
  }

  bold(text: string): string {
    return this.style(ANSI_BOLD, text);
  }

  dim(text: string): string {
    return this.style(ANSI_DIM, text);
  }

  write(text: string): void {
    this.stdout.write(text);
  }

  line(text = ""): void {
    this.stdout.write(`${text}\n`);
  }

  info(text: string): void {
    this.stdout.write(`${this.style(ANSI_CYAN, text)}\n`);
  }

  success(text: string): void {
    this.stdout.write(`${this.style(ANSI_GREEN, text)}\n`);
  }

  warn(text: string): void {
    this.stdout.write(`${this.style(ANSI_YELLOW, text)}\n`);
  }

  error(text: string): void {
    this.stderr.write(`${this.style(ANSI_RED, text)}\n`);
  }

  /** Renders an aligned plain-text / ANSI-safe table to stdout. */
  table(headers: readonly string[], rows: readonly (readonly string[])[]): void {
    const colCount = headers.length;
    const widths = headers.map((h) => stripAnsi(h).length);
    for (const row of rows) {
      for (let i = 0; i < colCount; i++) {
        const cell = row[i] ?? "";
        const len = stripAnsi(cell).length;
        if (len > widths[i]!) widths[i] = len;
      }
    }

    const formatRow = (cells: readonly string[]): string =>
      cells
        .map((cell, i) => {
          const pad = Math.max(0, widths[i]! - stripAnsi(cell).length);
          return `${cell}${" ".repeat(pad)}`;
        })
        .join("  ");

    this.line(this.bold(formatRow(headers)));
    this.line(widths.map((w) => "-".repeat(w)).join("  "));
    for (const row of rows) {
      const normalized = Array.from({ length: colCount }, (_, i) => row[i] ?? "");
      this.line(formatRow(normalized));
    }
  }
}
