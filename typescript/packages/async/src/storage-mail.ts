import { spawn } from "node:child_process";
import { randomBytes } from "node:crypto";
import { mkdir, readdir, readFile, rename, rm, stat, writeFile } from "node:fs/promises";
import path from "node:path";

export interface StorageDisk {
  put(filePath: string, data: Uint8Array | string): Promise<void>;
  get(filePath: string): Promise<Uint8Array | undefined>;
  getText(filePath: string): Promise<string | undefined>;
  exists(filePath: string): Promise<boolean>;
  delete(filePath: string): Promise<boolean>;
  copy(from: string, to: string): Promise<void>;
  move(from: string, to: string): Promise<void>;
  files(dir?: string): Promise<string[]>;
  directories(dir?: string): Promise<string[]>;
  size(filePath: string): Promise<number>;
  makeDirectory(dir: string): Promise<void>;
  deleteDirectory(dir: string): Promise<boolean>;
}

const UTF8_ENC = new TextEncoder();
const UTF8_DEC = new TextDecoder();

function normalizeDiskPath(p: string, allowEmpty = false): string {
  if (p.includes("\0")) {
    throw new Error(`Invalid disk path containing NUL byte: "${p}"`);
  }
  const unified = p.replace(/\\/g, "/");
  const rawSegments = unified.split("/");
  const cleanSegments: string[] = [];
  for (const seg of rawSegments) {
    if (seg === "" || seg === ".") continue;
    if (seg === "..") {
      throw new Error(`Invalid disk path containing '..' (path traversal rejected): "${p}"`);
    }
    cleanSegments.push(seg);
  }
  if (cleanSegments.length === 0 && !allowEmpty) {
    throw new Error(`Invalid empty disk path: "${p}"`);
  }
  return cleanSegments.join("/");
}

function addParentDirs(dirs: Set<string>, normalizedFilePath: string): void {
  const parts = normalizedFilePath.split("/");
  parts.pop();
  let acc = "";
  for (const part of parts) {
    acc = acc ? `${acc}/${part}` : part;
    dirs.add(acc);
  }
}

export class MemoryDisk implements StorageDisk {
  protected readonly fileStore = new Map<string, Uint8Array>();
  protected readonly dirStore = new Set<string>();

  async put(filePath: string, data: Uint8Array | string): Promise<void> {
    const clean = normalizeDiskPath(filePath);
    const bytes = typeof data === "string" ? UTF8_ENC.encode(data) : new Uint8Array(data);
    this.fileStore.set(clean, bytes);
    addParentDirs(this.dirStore, clean);
  }

  async get(filePath: string): Promise<Uint8Array | undefined> {
    const found = this.fileStore.get(normalizeDiskPath(filePath));
    return found ? new Uint8Array(found) : undefined;
  }

  async getText(filePath: string): Promise<string | undefined> {
    const bytes = await this.get(filePath);
    return bytes ? UTF8_DEC.decode(bytes) : undefined;
  }

  async exists(filePath: string): Promise<boolean> {
    return this.fileStore.has(normalizeDiskPath(filePath));
  }

  async delete(filePath: string): Promise<boolean> {
    return this.fileStore.delete(normalizeDiskPath(filePath));
  }

  async copy(from: string, to: string): Promise<void> {
    const src = normalizeDiskPath(from);
    const dst = normalizeDiskPath(to);
    const bytes = this.fileStore.get(src);
    if (!bytes) {
      throw new Error(`Source file not found: "${from}"`);
    }
    this.fileStore.set(dst, new Uint8Array(bytes));
    addParentDirs(this.dirStore, dst);
  }

  async move(from: string, to: string): Promise<void> {
    await this.copy(from, to);
    await this.delete(from);
  }

  async files(dir = ""): Promise<string[]> {
    const prefix = normalizeDiskPath(dir, true);
    const out: string[] = [];
    for (const key of this.fileStore.keys()) {
      if (!prefix || key.startsWith(`${prefix}/`)) {
        out.push(key);
      }
    }
    return out.sort();
  }

  async directories(dir = ""): Promise<string[]> {
    const prefix = normalizeDiskPath(dir, true);
    const out: string[] = [];
    for (const d of this.dirStore) {
      if (!prefix) {
        out.push(d);
      } else if (d.startsWith(`${prefix}/`)) {
        out.push(d);
      }
    }
    return out.sort();
  }

  async size(filePath: string): Promise<number> {
    const clean = normalizeDiskPath(filePath);
    const bytes = this.fileStore.get(clean);
    if (!bytes) {
      throw new Error(`File not found: "${filePath}"`);
    }
    return bytes.byteLength;
  }

  async makeDirectory(dir: string): Promise<void> {
    const clean = normalizeDiskPath(dir, true);
    if (!clean) return;
    const parts = clean.split("/");
    let acc = "";
    for (const part of parts) {
      acc = acc ? `${acc}/${part}` : part;
      this.dirStore.add(acc);
    }
  }

  async deleteDirectory(dir: string): Promise<boolean> {
    const clean = normalizeDiskPath(dir, true);
    let deleted = false;
    for (const key of [...this.fileStore.keys()]) {
      if (!clean || key.startsWith(`${clean}/`)) {
        this.fileStore.delete(key);
        deleted = true;
      }
    }
    for (const d of [...this.dirStore]) {
      if (!clean || d === clean || d.startsWith(`${clean}/`)) {
        this.dirStore.delete(d);
        deleted = true;
      }
    }
    return deleted;
  }
}

/**
 * Test fake for `StorageDisk` (in-memory) with Laravel-style storage assertions.
 */
export class StorageFake extends MemoryDisk {
  async assertExists(filePath: string, expectedContent?: string | Uint8Array): Promise<void> {
    const actual = await this.get(filePath);
    if (actual === undefined) {
      throw new Error(`Expected file "${filePath}" to exist on disk, but it was missing.`);
    }
    if (expectedContent !== undefined) {
      const expectedBytes =
        typeof expectedContent === "string"
          ? UTF8_ENC.encode(expectedContent)
          : expectedContent;
      if (
        actual.byteLength !== expectedBytes.byteLength ||
        !actual.every((b, i) => b === expectedBytes[i])
      ) {
        throw new Error(
          `File "${filePath}" content mismatch:\nexpected: ${UTF8_DEC.decode(expectedBytes)}\nactual:   ${UTF8_DEC.decode(actual)}`,
        );
      }
    }
  }

  async assertMissing(filePath: string): Promise<void> {
    if (await this.exists(filePath)) {
      throw new Error(`Expected file "${filePath}" to be missing, but it exists.`);
    }
  }

  async assertDirectoryEmpty(dir = ""): Promise<void> {
    const list = await this.files(dir);
    if (list.length > 0) {
      throw new Error(
        `Expected directory "${dir}" to be empty, but found ${list.length} file(s): [${list.join(", ")}].`,
      );
    }
  }

  async assertCount(dir: string, expected: number): Promise<void> {
    const list = await this.files(dir);
    if (list.length !== expected) {
      throw new Error(
        `Expected directory "${dir}" to contain ${expected} file(s), got ${list.length}.`,
      );
    }
  }

  reset(): void {
    this.fileStore.clear();
    this.dirStore.clear();
  }
}

export class LocalDisk implements StorageDisk {
  private readonly root: string;

  constructor(rootDir: string) {
    this.root = path.resolve(rootDir);
  }

  private resolveSafe(filePath: string, allowEmpty = false): string {
    const clean = normalizeDiskPath(filePath, allowEmpty);
    const full = clean ? path.resolve(this.root, clean) : this.root;
    if (full !== this.root && !full.startsWith(this.root + path.sep)) {
      throw new Error(`Path traversal rejected: "${filePath}"`);
    }
    return full;
  }

  /** Atomic write via same-directory temp file + rename. */
  async put(filePath: string, data: Uint8Array | string): Promise<void> {
    const target = this.resolveSafe(filePath);
    const dir = path.dirname(target);
    await mkdir(dir, { recursive: true });
    const tmpName = `.${path.basename(target)}.${process.pid}.${randomBytes(8).toString("hex")}.tmp`;
    const tmpPath = path.join(dir, tmpName);
    try {
      await writeFile(tmpPath, data);
      await rename(tmpPath, target);
    } catch (err) {
      try {
        await rm(tmpPath, { force: true });
      } catch {
        // Ignore cleanup errors
      }
      throw err;
    }
  }

  async get(filePath: string): Promise<Uint8Array | undefined> {
    const target = this.resolveSafe(filePath);
    try {
      const buf = await readFile(target);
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
    const target = this.resolveSafe(filePath);
    try {
      await stat(target);
      return true;
    } catch {
      return false;
    }
  }

  async delete(filePath: string): Promise<boolean> {
    const target = this.resolveSafe(filePath);
    try {
      await rm(target, { force: false });
      return true;
    } catch {
      return false;
    }
  }

  async copy(from: string, to: string): Promise<void> {
    const src = this.resolveSafe(from);
    const buf = await readFile(src);
    await this.put(to, new Uint8Array(buf));
  }

  async move(from: string, to: string): Promise<void> {
    const src = this.resolveSafe(from);
    const dst = this.resolveSafe(to);
    await mkdir(path.dirname(dst), { recursive: true });
    try {
      await rename(src, dst);
    } catch (err) {
      const code = (err as NodeJS.ErrnoException).code;
      if (code === "EXDEV") {
        await this.copy(from, to);
        await rm(src, { force: false });
        return;
      }
      throw err;
    }
  }

  async files(dir = ""): Promise<string[]> {
    const start = this.resolveSafe(dir, true);
    const out: string[] = [];
    const walk = async (current: string): Promise<void> => {
      let entries;
      try {
        entries = await readdir(current, { withFileTypes: true });
      } catch {
        return;
      }
      for (const entry of entries) {
        const full = path.join(current, entry.name);
        if (entry.isDirectory()) {
          await walk(full);
        } else if (entry.isFile()) {
          out.push(path.relative(this.root, full).split(path.sep).join("/"));
        }
      }
    };
    await walk(start);
    return out.sort();
  }

  async directories(dir = ""): Promise<string[]> {
    const start = this.resolveSafe(dir, true);
    const out: string[] = [];
    const walk = async (current: string): Promise<void> => {
      let entries;
      try {
        entries = await readdir(current, { withFileTypes: true });
      } catch {
        return;
      }
      for (const entry of entries) {
        if (entry.isDirectory()) {
          const full = path.join(current, entry.name);
          out.push(path.relative(this.root, full).split(path.sep).join("/"));
          await walk(full);
        }
      }
    };
    await walk(start);
    return out.sort();
  }

  async size(filePath: string): Promise<number> {
    const st = await stat(this.resolveSafe(filePath));
    return st.size;
  }

  async makeDirectory(dir: string): Promise<void> {
    await mkdir(this.resolveSafe(dir, true), { recursive: true });
  }

  async deleteDirectory(dir: string): Promise<boolean> {
    const target = this.resolveSafe(dir, true);
    if (target === this.root) {
      let entries;
      try {
        entries = await readdir(this.root);
      } catch {
        return false;
      }
      if (entries.length === 0) return false;
      for (const name of entries) {
        await rm(path.join(this.root, name), { recursive: true, force: true });
      }
      return true;
    }
    try {
      await stat(target);
      await rm(target, { recursive: true, force: false });
      return true;
    } catch {
      return false;
    }
  }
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
