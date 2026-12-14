import { spawn } from "node:child_process";
import { mkdir, readFile, rm, stat, writeFile } from "node:fs/promises";
import path from "node:path";

export interface StorageDisk {
  put(filePath: string, data: Uint8Array | string): Promise<void>;
  get(filePath: string): Promise<Uint8Array | undefined>;
  getText(filePath: string): Promise<string | undefined>;
  exists(filePath: string): Promise<boolean>;
  delete(filePath: string): Promise<boolean>;
}

const UTF8_ENC = new TextEncoder();
const UTF8_DEC = new TextDecoder();

export class MemoryDisk implements StorageDisk {
  private readonly files = new Map<string, Uint8Array>();

  async put(filePath: string, data: Uint8Array | string): Promise<void> {
    const clean = normalizeDiskPath(filePath);
    const bytes = typeof data === "string" ? UTF8_ENC.encode(data) : new Uint8Array(data);
    this.files.set(clean, bytes);
  }

  async get(filePath: string): Promise<Uint8Array | undefined> {
    const found = this.files.get(normalizeDiskPath(filePath));
    return found ? new Uint8Array(found) : undefined;
  }

  async getText(filePath: string): Promise<string | undefined> {
    const bytes = await this.get(filePath);
    return bytes ? UTF8_DEC.decode(bytes) : undefined;
  }

  async exists(filePath: string): Promise<boolean> {
    return this.files.has(normalizeDiskPath(filePath));
  }

  async delete(filePath: string): Promise<boolean> {
    return this.files.delete(normalizeDiskPath(filePath));
  }
}

export class LocalDisk implements StorageDisk {
  private readonly root: string;

  constructor(rootDir: string) {
    this.root = path.resolve(rootDir);
  }

  private resolveSafe(filePath: string): string {
    const clean = normalizeDiskPath(filePath);
    const full = path.resolve(this.root, clean);
    if (!full.startsWith(this.root + path.sep) && full !== this.root) {
      throw new Error(`Path traversal rejected: "${filePath}"`);
    }
    return full;
  }

  async put(filePath: string, data: Uint8Array | string): Promise<void> {
    const target = this.resolveSafe(filePath);
    await mkdir(path.dirname(target), { recursive: true });
    await writeFile(target, data);
  }

  async get(filePath: string): Promise<Uint8Array | undefined> {
    try {
      const buf = await readFile(this.resolveSafe(filePath));
      return new Uint8Array(buf);
    } catch {
      return undefined;
    }
  }

  async getText(filePath: string): Promise<string | undefined> {
    const bytes = await this.get(filePath);
    return bytes ? UTF8_DEC.decode(bytes) : undefined;
  }

  async exists(filePath: string): Promise<boolean> {
    try {
      await stat(this.resolveSafe(filePath));
      return true;
    } catch {
      return false;
    }
  }

  async delete(filePath: string): Promise<boolean> {
    try {
      await rm(this.resolveSafe(filePath), { force: false });
      return true;
    } catch {
      return false;
    }
  }
}

function normalizeDiskPath(p: string): string {
  const clean = p.replace(/^\/+/, "");
  if (clean.includes("..")) {
    throw new Error(`Invalid disk path containing '..': "${p}"`);
  }
  return clean;
}

export interface MailMessage {
  readonly from?: string;
  readonly to: readonly string[];
  readonly cc?: readonly string[];
  readonly subject: string;
  readonly html?: string;
  readonly text?: string;
}

export interface Mailer {
  send(message: MailMessage): Promise<void>;
}

export class MailFake implements Mailer {
  readonly sent: MailMessage[] = [];

  async send(message: MailMessage): Promise<void> {
    this.sent.push(structuredClone(message));
  }

  assertSent(predicate: (m: MailMessage) => boolean, description = "matching email"): void {
    if (!this.sent.some(predicate)) {
      throw new Error(`Expected ${description} to be sent.`);
    }
  }
}

export interface ProcessResult {
  readonly exitCode: number;
  readonly stdout: string;
  readonly stderr: string;
}

export class ProcessRunner {
  async run(command: string, args: readonly string[] = [], cwd?: string): Promise<ProcessResult> {
    return new Promise((resolve, reject) => {
      const child = spawn(command, [...args], { cwd, stdio: ["ignore", "pipe", "pipe"] });
      let stdout = "";
      let stderr = "";
      child.stdout.on("data", (d: Buffer) => {
        stdout += d.toString("utf8");
      });
      child.stderr.on("data", (d: Buffer) => {
        stderr += d.toString("utf8");
      });
      child.on("error", reject);
      child.on("close", (code) => {
        resolve({ exitCode: code ?? 0, stdout, stderr });
      });
    });
  }
}

export class ProcessFake {
  readonly ran: Array<{ command: string; args: readonly string[] }> = [];
  private readonly stubs = new Map<string, ProcessResult>();

  stub(commandPrefix: string, result: Partial<ProcessResult>): this {
    this.stubs.set(commandPrefix, {
      exitCode: result.exitCode ?? 0,
      stdout: result.stdout ?? "",
      stderr: result.stderr ?? "",
    });
    return this;
  }

  async run(command: string, args: readonly string[] = []): Promise<ProcessResult> {
    this.ran.push({ command, args: [...args] });
    const full = [command, ...args].join(" ");
    for (const [prefix, res] of this.stubs.entries()) {
      if (full.startsWith(prefix)) return res;
    }
    return { exitCode: 0, stdout: "", stderr: "" };
  }
}
