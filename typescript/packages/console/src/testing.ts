import type { Application } from "@tarvajs/core";
import {
  ConsoleApplication,
  type ConsoleCommand,
  type ConsoleOptions,
} from "./console.js";
import { BufferedWriter, stripAnsi } from "./output.js";
import { tokenizeCommandLine } from "./parser.js";

function normalizeNewlines(text: string): string {
  return text.replaceAll("\r\n", "\n");
}

function splitLines(text: string): string[] {
  const normalized = normalizeNewlines(text);
  if (normalized.length === 0) return [];
  const trimmed = normalized.endsWith("\n") ? normalized.slice(0, -1) : normalized;
  return trimmed.split("\n");
}

/**
 * Result of running a console command via `TestConsole.call(...)` with fluent Laravel-style
 * assertions over exit code, stdout, and stderr.
 */
export class PendingCommand {
  readonly exitCode: number;
  readonly output: string;
  readonly errorOutput: string;

  constructor(exitCode: number, output: string, errorOutput: string) {
    this.exitCode = exitCode;
    this.output = stripAnsi(output);
    this.errorOutput = stripAnsi(errorOutput);
  }

  outputLines(): readonly string[] {
    return splitLines(this.output);
  }

  errorLines(): readonly string[] {
    return splitLines(this.errorOutput);
  }

  assertExitCode(expected: number): this {
    if (this.exitCode !== expected) {
      throw new Error(
        `Expected exit code ${expected}, got ${this.exitCode}.\nstdout:\n${this.output}` +
          (this.errorOutput ? `\nstderr:\n${this.errorOutput}` : ""),
      );
    }
    return this;
  }

  assertSuccessful(): this {
    return this.assertExitCode(0);
  }

  assertOk(): this {
    return this.assertSuccessful();
  }

  assertFailed(): this {
    if (this.exitCode === 0) {
      throw new Error(
        `Expected command to fail (non-zero exit code), but got 0.\nstdout:\n${this.output}`,
      );
    }
    return this;
  }

  /**
   * Asserts that stdout contains a line equal to `expected` (or, if `expected` spans multiple
   * lines, that normalized stdout contains the block).
   */
  expectsOutput(expected: string): this {
    if (expected.includes("\n")) {
      const normOut = normalizeNewlines(this.output);
      const normExp = normalizeNewlines(expected);
      if (!normOut.includes(normExp)) {
        throw new Error(
          `Expected output to contain:\n${expected}\nActual output:\n${this.output}`,
        );
      }
      return this;
    }
    const found = this.outputLines().some((line) => line === expected);
    if (!found) {
      throw new Error(
        `Expected output line [${expected}] not found.\nActual output:\n${this.output}`,
      );
    }
    return this;
  }

  expectsOutputToContain(substring: string): this {
    if (!this.output.includes(substring)) {
      throw new Error(
        `Expected output to contain [${substring}].\nActual output:\n${this.output}`,
      );
    }
    return this;
  }

  doesntExpectOutput(unexpected: string): this {
    if (this.output.includes(unexpected)) {
      throw new Error(
        `Expected output NOT to contain [${unexpected}].\nActual output:\n${this.output}`,
      );
    }
    return this;
  }

  doesntExpectOutputToContain(substring: string): this {
    return this.doesntExpectOutput(substring);
  }

  /** Asserts that stderr contains `expected` (matching either a full line or substring). */
  expectsErrorOutput(expected: string): this {
    if (!this.errorOutput.includes(expected)) {
      throw new Error(
        `Expected error output to contain [${expected}].\nActual stderr:\n${this.errorOutput}`,
      );
    }
    return this;
  }

  expectsErrorOutputToContain(substring: string): this {
    return this.expectsErrorOutput(substring);
  }
}

/**
 * In-process console command test harness capturing ANSI-free stdout/stderr and returning a
 * fluent `PendingCommand` for assertions.
 */
export class TestConsole {
  readonly console: ConsoleApplication;

  constructor(consoleApp: ConsoleApplication) {
    this.console = consoleApp;
  }

  static of(
    appOrConsole: Application | ConsoleApplication,
    options: Omit<ConsoleOptions, "app"> = {},
  ): TestConsole {
    if (appOrConsole instanceof ConsoleApplication) {
      return new TestConsole(appOrConsole);
    }
    return new TestConsole(new ConsoleApplication({ ...options, app: appOrConsole }));
  }

  register(command: ConsoleCommand): this {
    this.console.register(command);
    return this;
  }

  /**
   * Executes a console command (accepts `call("route:list", "--method", "GET")`,
   * `call("route:list --method GET")`, or `call(["route:list", "--method", "GET"])`).
   */
  async call(
    cmdOrArgv: string | readonly string[],
    ...args: string[]
  ): Promise<PendingCommand> {
    let argv: string[];
    if (Array.isArray(cmdOrArgv)) {
      argv = [...cmdOrArgv, ...args];
    } else if (args.length === 0 && /\s/.test(cmdOrArgv as string)) {
      argv = tokenizeCommandLine(cmdOrArgv as string);
    } else {
      argv = [cmdOrArgv as string, ...args];
    }

    const stdout = new BufferedWriter();
    const stderr = new BufferedWriter();
    this.console.withOutput(stdout, stderr, false);
    const exitCode = await this.console.run(argv);
    return new PendingCommand(exitCode, stdout.toString(), stderr.toString());
  }

  /** Alias for `call(...)`. */
  artisan(cmdOrArgv: string | readonly string[], ...args: string[]): Promise<PendingCommand> {
    return this.call(cmdOrArgv, ...args);
  }
}
