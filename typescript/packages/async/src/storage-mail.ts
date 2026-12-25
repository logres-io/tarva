import { spawn, type ChildProcess } from "node:child_process";
import { createHmac, randomBytes, timingSafeEqual } from "node:crypto";
import { chmod, mkdir, open, readdir, readFile, rename, rm, stat, writeFile } from "node:fs/promises";
import type { FileHandle } from "node:fs/promises";
import path from "node:path";
import { Current } from "@tarvajs/core";

export type StorageVisibility = "public" | "private";

export type ByteStreamInput = ReadableStream<Uint8Array> | AsyncIterable<Uint8Array>;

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
  putStream?(filePath: string, stream: ByteStreamInput): Promise<void>;
  readStream?(filePath: string): Promise<ReadableStream<Uint8Array> | undefined>;
  visibility?(filePath: string): Promise<StorageVisibility>;
  setVisibility?(filePath: string, visibility: StorageVisibility): Promise<void>;
  temporaryUrl?(filePath: string, expiresSeconds?: number): string;
}

const UTF8_ENC = new TextEncoder();
const UTF8_DEC = new TextDecoder();
const READ_CHUNK_BYTES = 64 * 1024;

function nowMs(): number {
  return Current.hasApp() ? Current.app().clock.now().getTime() : Date.now();
}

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

async function collectByteStream(stream: ByteStreamInput): Promise<Uint8Array> {
  const chunks: Uint8Array[] = [];
  let total = 0;
  if (stream instanceof ReadableStream) {
    const reader = stream.getReader();
    try {
      while (true) {
        const { done, value } = await reader.read();
        if (done) break;
        if (value) {
          const chunk = value instanceof Uint8Array ? value : new Uint8Array(value);
          chunks.push(chunk);
          total += chunk.byteLength;
        }
      }
    } finally {
      reader.releaseLock();
    }
  } else {
    for await (const value of stream) {
      const chunk = value instanceof Uint8Array ? value : new Uint8Array(value);
      chunks.push(chunk);
      total += chunk.byteLength;
    }
  }
  const out = new Uint8Array(total);
  let offset = 0;
  for (const c of chunks) {
    out.set(c, offset);
    offset += c.byteLength;
  }
  return out;
}

export class MemoryDisk implements StorageDisk {
  protected readonly fileStore = new Map<string, Uint8Array>();
  protected readonly dirStore = new Set<string>();
  protected readonly visibilityStore = new Map<string, StorageVisibility>();

  async put(filePath: string, data: Uint8Array | string): Promise<void> {
    const clean = normalizeDiskPath(filePath);
    const bytes = typeof data === "string" ? UTF8_ENC.encode(data) : new Uint8Array(data);
    this.fileStore.set(clean, bytes);
    if (!this.visibilityStore.has(clean)) {
      this.visibilityStore.set(clean, "private");
    }
    addParentDirs(this.dirStore, clean);
  }

  async putStream(filePath: string, stream: ByteStreamInput): Promise<void> {
    const bytes = await collectByteStream(stream);
    await this.put(filePath, bytes);
  }

  async get(filePath: string): Promise<Uint8Array | undefined> {
    const found = this.fileStore.get(normalizeDiskPath(filePath));
    return found ? new Uint8Array(found) : undefined;
  }

  async readStream(filePath: string): Promise<ReadableStream<Uint8Array> | undefined> {
    const bytes = await this.get(filePath);
    if (bytes === undefined) return undefined;
    return new ReadableStream<Uint8Array>({
      start(controller) {
        controller.enqueue(bytes);
        controller.close();
      },
    });
  }

  async getText(filePath: string): Promise<string | undefined> {
    const bytes = await this.get(filePath);
    return bytes ? UTF8_DEC.decode(bytes) : undefined;
  }

  async exists(filePath: string): Promise<boolean> {
    return this.fileStore.has(normalizeDiskPath(filePath));
  }

  async delete(filePath: string): Promise<boolean> {
    const clean = normalizeDiskPath(filePath);
    this.visibilityStore.delete(clean);
    return this.fileStore.delete(clean);
  }

  async copy(from: string, to: string): Promise<void> {
    const src = normalizeDiskPath(from);
    const dst = normalizeDiskPath(to);
    const bytes = this.fileStore.get(src);
    if (!bytes) {
      throw new Error(`Source file not found: "${from}"`);
    }
    this.fileStore.set(dst, new Uint8Array(bytes));
    this.visibilityStore.set(dst, this.visibilityStore.get(src) ?? "private");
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

  async visibility(filePath: string): Promise<StorageVisibility> {
    const clean = normalizeDiskPath(filePath);
    if (!this.fileStore.has(clean)) {
      throw new Error(`File not found: "${filePath}"`);
    }
    return this.visibilityStore.get(clean) ?? "private";
  }

  async setVisibility(filePath: string, visibility: StorageVisibility): Promise<void> {
    const clean = normalizeDiskPath(filePath);
    if (!this.fileStore.has(clean)) {
      throw new Error(`File not found: "${filePath}"`);
    }
    this.visibilityStore.set(clean, visibility);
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
        this.visibilityStore.delete(key);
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
  static create(): StorageFake {
    return new StorageFake();
  }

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
    this.visibilityStore.clear();
  }
}

export interface LocalDiskOptions {
  /** Base URL used when generating HMAC-signed temporary URLs (default: `"http://localhost/storage"`). */
  readonly baseUrl?: string;
  /** Secret key used for HMAC-SHA256 signing and verification of `temporaryUrl()`. */
  readonly signingSecret?: string;
  /** Default POSIX visibility applied to newly created files (`"private"` -> `0o600`, `"public"` -> `0o644`). */
  readonly defaultVisibility?: StorageVisibility;
}

export interface TemporaryUrlVerification {
  readonly valid: boolean;
  readonly path?: string;
  readonly expired?: boolean;
}

export class LocalDisk implements StorageDisk {
  private readonly root: string;
  private readonly options: LocalDiskOptions;

  constructor(rootDir: string, options: LocalDiskOptions = {}) {
    this.root = path.resolve(rootDir);
    this.options = options;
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
      if (this.options.defaultVisibility) {
        await chmod(tmpPath, this.options.defaultVisibility === "public" ? 0o644 : 0o600);
      }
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

  /** Streams bytes atomically to disk via a temp file + rename. */
  async putStream(filePath: string, stream: ByteStreamInput): Promise<void> {
    const target = this.resolveSafe(filePath);
    const dir = path.dirname(target);
    await mkdir(dir, { recursive: true });
    const tmpName = `.${path.basename(target)}.${process.pid}.${randomBytes(8).toString("hex")}.tmp`;
    const tmpPath = path.join(dir, tmpName);
    const file = await open(tmpPath, "w");

    try {
      try {
        if (stream instanceof ReadableStream) {
          const reader = stream.getReader();
          try {
            while (true) {
              const { done, value } = await reader.read();
              if (done) break;
              if (value) await file.appendFile(value);
            }
          } finally {
            reader.releaseLock();
          }
        } else {
          for await (const chunk of stream) {
            await file.appendFile(chunk);
          }
        }
      } finally {
        await file.close();
      }
      if (this.options.defaultVisibility) {
        await chmod(tmpPath, this.options.defaultVisibility === "public" ? 0o644 : 0o600);
      }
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

  async readStream(filePath: string): Promise<ReadableStream<Uint8Array> | undefined> {
    const target = this.resolveSafe(filePath);
    try {
      if (!(await stat(target)).isFile()) return undefined;
    } catch {
      return undefined;
    }
    // Opened at the first read, so that a stream nobody reads holds no file open.
    let file: FileHandle | undefined;
    return new ReadableStream<Uint8Array>(
      {
        async pull(controller) {
          try {
            file ??= await open(target, "r");
            const chunk = new Uint8Array(READ_CHUNK_BYTES);
            const { bytesRead } = await file.read(chunk, 0, chunk.byteLength, null);
            if (bytesRead > 0) {
              controller.enqueue(chunk.subarray(0, bytesRead));
              return;
            }
            await file.close();
            controller.close();
          } catch (err) {
            await file?.close().catch(() => undefined);
            throw err;
          }
        },
        async cancel() {
          await file?.close();
        },
      },
      { highWaterMark: 0 },
    );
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

  async visibility(filePath: string): Promise<StorageVisibility> {
    const st = await stat(this.resolveSafe(filePath));
    return (st.mode & 0o004) !== 0 ? "public" : "private";
  }

  async setVisibility(filePath: string, visibility: StorageVisibility): Promise<void> {
    const target = this.resolveSafe(filePath);
    await chmod(target, visibility === "public" ? 0o644 : 0o600);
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

  /**
   * Generates a locally HMAC-SHA256 signed temporary URL for `filePath`.
   */
  temporaryUrl(
    filePath: string,
    expiresSeconds = 900,
    opts?: { readonly baseUrl?: string; readonly signingSecret?: string },
  ): string {
    const secret = opts?.signingSecret ?? this.options.signingSecret;
    if (!secret) {
      throw new Error("LocalDisk.temporaryUrl() requires a `signingSecret` option.");
    }
    const clean = normalizeDiskPath(filePath);
    const baseUrl = (opts?.baseUrl ?? this.options.baseUrl ?? "http://localhost/storage").replace(
      /\/+$/,
      "",
    );
    const expires = Math.floor(nowMs() / 1000) + Math.max(1, Math.floor(expiresSeconds));
    const signature = createHmac("sha256", secret).update(`${clean}:${expires}`).digest("hex");
    const encodedPath = clean
      .split("/")
      .map((s) => encodeURIComponent(s))
      .join("/");
    return `${baseUrl}/${encodedPath}?expires=${expires}&signature=${signature}`;
  }

  /**
   * Verifies a locally HMAC-SHA256 signed temporary URL generated by `temporaryUrl()`.
   */
  verifyTemporaryUrl(
    url: string,
    opts?: string | { readonly baseUrl?: string; readonly signingSecret?: string },
  ): TemporaryUrlVerification {
    const secret =
      (typeof opts === "string" ? opts : opts?.signingSecret) ?? this.options.signingSecret;
    if (!secret) {
      throw new Error("LocalDisk.verifyTemporaryUrl() requires a `signingSecret`.");
    }
    const baseUrl = (
      (typeof opts === "object" ? opts.baseUrl : undefined) ??
      this.options.baseUrl ??
      "http://localhost/storage"
    ).replace(/\/+$/, "");

    let parsed: URL;
    let parsedBase: URL;
    try {
      // Either may be only a path, such as "/storage/a.pdf".
      parsed = new URL(url, "http://localhost");
      parsedBase = new URL(baseUrl, "http://localhost");
    } catch {
      return { valid: false };
    }

    const expiresRaw = parsed.searchParams.get("expires");
    const signature = parsed.searchParams.get("signature");
    if (!expiresRaw || !signature || !/^\d+$/.test(expiresRaw)) {
      return { valid: false };
    }

    const basePrefix = parsedBase.pathname.replace(/\/+$/, "");
    let relPath = parsed.pathname;
    if (basePrefix && relPath.startsWith(`${basePrefix}/`)) {
      relPath = relPath.slice(basePrefix.length + 1);
    } else {
      relPath = relPath.replace(/^\/+/, "");
    }
    let clean: string;
    try {
      const decoded = relPath
        .split("/")
        .map((s) => decodeURIComponent(s))
        .join("/");
      clean = normalizeDiskPath(decoded);
    } catch {
      return { valid: false };
    }

    const expected = createHmac("sha256", secret).update(`${clean}:${expiresRaw}`).digest("hex");
    const sigBuf = Buffer.from(signature, "utf8");
    const expBuf = Buffer.from(expected, "utf8");
    if (sigBuf.length !== expBuf.length || !timingSafeEqual(sigBuf, expBuf)) {
      return { valid: false };
    }

    const expires = Number.parseInt(expiresRaw, 10);
    const nowSec = Math.floor(nowMs() / 1000);
    if (nowSec > expires) {
      return { valid: false, path: clean, expired: true };
    }
    return { valid: true, path: clean, expired: false };
  }
}

/**
 * Multi-disk storage registry (`StorageManager`) with named disks, default disk delegation,
 * and `fake()` replacement for tests.
 */
export class StorageManager {
  private readonly disks = new Map<string, StorageDisk>();
  private defaultDiskName: string;

  constructor(defaultDisk?: StorageDisk, defaultName = "default") {
    this.defaultDiskName = defaultName;
    this.disks.set(defaultName, defaultDisk ?? new MemoryDisk());
  }

  register(name: string, disk: StorageDisk): this {
    this.disks.set(name, disk);
    return this;
  }

  setDefault(name: string): this {
    if (!this.disks.has(name)) {
      throw new Error(`Storage disk "${name}" is not registered.`);
    }
    this.defaultDiskName = name;
    return this;
  }

  disk(name?: string): StorageDisk {
    const target = name ?? this.defaultDiskName;
    const found = this.disks.get(target);
    if (!found) {
      throw new Error(`Storage disk "${target}" is not registered.`);
    }
    return found;
  }

  /** Replaces `name` (or the default disk) with a fresh in-memory `StorageFake` and returns it. */
  fake(name?: string): StorageFake {
    const target = name ?? this.defaultDiskName;
    const f = new StorageFake();
    this.disks.set(target, f);
    return f;
  }

  put(filePath: string, data: Uint8Array | string): Promise<void> {
    return this.disk().put(filePath, data);
  }
  get(filePath: string): Promise<Uint8Array | undefined> {
    return this.disk().get(filePath);
  }
  getText(filePath: string): Promise<string | undefined> {
    return this.disk().getText(filePath);
  }
  exists(filePath: string): Promise<boolean> {
    return this.disk().exists(filePath);
  }
  delete(filePath: string): Promise<boolean> {
    return this.disk().delete(filePath);
  }
  copy(from: string, to: string): Promise<void> {
    return this.disk().copy(from, to);
  }
  move(from: string, to: string): Promise<void> {
    return this.disk().move(from, to);
  }
  files(dir?: string): Promise<string[]> {
    return this.disk().files(dir);
  }
  directories(dir?: string): Promise<string[]> {
    return this.disk().directories(dir);
  }
  size(filePath: string): Promise<number> {
    return this.disk().size(filePath);
  }
  makeDirectory(dir: string): Promise<void> {
    return this.disk().makeDirectory(dir);
  }
  deleteDirectory(dir: string): Promise<boolean> {
    return this.disk().deleteDirectory(dir);
  }
}

// ---- Mail Core Types ----

export interface MailAttachment {
  readonly filename: string;
  readonly content: Uint8Array | string;
  readonly contentType?: string;
}

export interface MailMessage {
  readonly from?: string;
  readonly to: readonly string[];
  readonly cc?: readonly string[];
  readonly bcc?: readonly string[];
  readonly replyTo?: string;
  readonly subject: string;
  readonly html?: string;
  readonly text?: string;
  readonly attachments?: readonly MailAttachment[];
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

// ---- Processes ----

export interface ProcessResult {
  readonly exitCode: number;
  readonly stdout: string;
  readonly stderr: string;
  readonly successful?: boolean;
  readonly timedOut?: boolean;
}

export type ProcessOutputHandler = (type: "stdout" | "stderr", chunk: string) => void;

export class ProcessTimeoutError extends Error {
  constructor(
    readonly result: ProcessResult,
    readonly idle: boolean,
    command?: string,
  ) {
    super(
      idle
        ? `Process idle timeout exceeded${command ? `: ${command}` : ""}`
        : `Process timeout exceeded${command ? `: ${command}` : ""}`,
    );
    this.name = "ProcessTimeoutError";
  }
}

export class ProcessFailedError extends Error {
  constructor(
    readonly result: ProcessResult,
    readonly command: string,
  ) {
    super(
      `Process "${command}" failed with exit code ${result.exitCode}${result.stderr ? `: ${result.stderr.trim()}` : ""}`,
    );
    this.name = "ProcessFailedError";
  }
}

export class StrayProcessError extends Error {
  constructor(readonly command: string) {
    super(`Unexpected stray process invocation: "${command}"`);
    this.name = "StrayProcessError";
  }
}

interface ProcessRunnerConfig {
  readonly cwd?: string;
  readonly env?: Record<string, string>;
  readonly unsetEnvKeys?: readonly string[];
  readonly stdin?: string | Uint8Array;
  readonly timeoutMs?: number;
  readonly idleTimeoutMs?: number;
  readonly outputHandler?: ProcessOutputHandler;
  readonly requireSuccess: boolean;
  readonly quiet: boolean;
}

/**
 * Handle to a running (or faked) child process returned by `ProcessRunner.start(...)`.
 */
export class RunningProcess {
  private readonly child: ChildProcess | undefined;
  private readonly commandLine: string;
  private readonly resultPromise: Promise<ProcessResult>;
  private readonly chunks: string[] = [];
  private readonly chunkListeners = new Set<(chunk: string) => void>();
  private alive = false;
  private settled = false;
  private stdoutBuf = "";
  private stderrBuf = "";
  private forceKilledByTimeout = false;
  private idleTimedOut = false;

  private constructor(
    commandLine: string,
    child: ChildProcess | undefined,
    init:
      | { readonly kind: "live"; readonly config: ProcessRunnerConfig }
      | { readonly kind: "faked"; readonly result?: ProcessResult; readonly error?: Error; readonly requireSuccess: boolean },
  ) {
    this.commandLine = commandLine;
    this.child = child;

    if (init.kind === "faked") {
      this.alive = false;
      this.settled = true;
      if (init.result) {
        if (init.result.stdout) this.chunks.push(init.result.stdout);
        if (init.result.stderr) this.chunks.push(init.result.stderr);
      }
      if (init.error) {
        this.resultPromise = Promise.reject(init.error);
        // Prevent unhandled rejection before caller calls waitForResult()
        this.resultPromise.catch(() => {});
      } else {
        const res = init.result!;
        if (init.requireSuccess && res.exitCode !== 0) {
          this.resultPromise = Promise.reject(new ProcessFailedError(res, commandLine));
          this.resultPromise.catch(() => {});
        } else {
          this.resultPromise = Promise.resolve(res);
        }
      }
      return;
    }

    const proc = child!;
    const cfg = init.config;
    this.alive = true;

    let totalTimer: ReturnType<typeof setTimeout> | undefined;
    let idleTimer: ReturnType<typeof setTimeout> | undefined;

    const clearTimers = () => {
      if (totalTimer) clearTimeout(totalTimer);
      if (idleTimer) clearTimeout(idleTimer);
      totalTimer = undefined;
      idleTimer = undefined;
    };

    const killTree = (sig: NodeJS.Signals) => {
      if (process.platform !== "win32" && proc.pid) {
        try {
          process.kill(-proc.pid, sig);
          return;
        } catch {
          // Fallback to direct kill if process group already exited
        }
      }
      try {
        proc.kill(sig);
      } catch {
        // Ignore if already exited
      }
    };

    const killForTimeout = (idle: boolean) => {
      if (this.settled) return;
      this.forceKilledByTimeout = true;
      this.idleTimedOut = idle;
      killTree("SIGKILL");
    };

    const resetIdleTimer = () => {
      if (!cfg.idleTimeoutMs || cfg.idleTimeoutMs <= 0 || this.settled) return;
      if (idleTimer) clearTimeout(idleTimer);
      idleTimer = setTimeout(() => killForTimeout(true), cfg.idleTimeoutMs);
      idleTimer.unref?.();
    };

    if (cfg.timeoutMs && cfg.timeoutMs > 0) {
      totalTimer = setTimeout(() => killForTimeout(false), cfg.timeoutMs);
      totalTimer.unref?.();
    }
    resetIdleTimer();

    if (proc.stdin) {
      proc.stdin.on("error", () => {
        // Ignore EPIPE when process exits before consuming stdin
      });
      if (cfg.stdin !== undefined) {
        proc.stdin.end(cfg.stdin);
      } else {
        proc.stdin.end();
      }
    }

    const handleChunk = (kind: "stdout" | "stderr", raw: Buffer) => {
      resetIdleTimer();
      const text = raw.toString("utf8");
      if (!cfg.quiet) {
        if (kind === "stdout") this.stdoutBuf += text;
        else this.stderrBuf += text;
      }
      this.chunks.push(text);
      for (const listener of this.chunkListeners) {
        listener(text);
      }
      cfg.outputHandler?.(kind, text);
    };

    proc.stdout?.on("data", (d: Buffer) => handleChunk("stdout", d));
    proc.stderr?.on("data", (d: Buffer) => handleChunk("stderr", d));

    this.resultPromise = new Promise<ProcessResult>((resolve, reject) => {
      proc.on("error", (err) => {
        this.alive = false;
        this.settled = true;
        clearTimers();
        reject(err);
      });

      proc.on("close", (code) => {
        this.alive = false;
        this.settled = true;
        clearTimers();
        const exitCode = code ?? (this.forceKilledByTimeout ? -1 : 0);
        const result: ProcessResult = {
          exitCode,
          stdout: cfg.quiet ? "" : this.stdoutBuf,
          stderr: cfg.quiet ? "" : this.stderrBuf,
          successful: exitCode === 0 && !this.forceKilledByTimeout,
          timedOut: this.forceKilledByTimeout,
        };
        if (this.forceKilledByTimeout) {
          reject(new ProcessTimeoutError(result, this.idleTimedOut, this.commandLine));
          return;
        }
        if (cfg.requireSuccess && exitCode !== 0) {
          reject(new ProcessFailedError(result, this.commandLine));
          return;
        }
        resolve(result);
      });
    });
    // Prevent spurious unhandledRejection if caller inspects pid/waitUntil before awaiting waitForResult()
    this.resultPromise.catch(() => {});
  }

  /** @internal */
  static _spawn(command: string, args: readonly string[], config: ProcessRunnerConfig): RunningProcess {
    const env: NodeJS.ProcessEnv = { ...process.env, ...(config.env ?? {}) };
    if (config.unsetEnvKeys) {
      for (const key of config.unsetEnvKeys) {
        delete env[key];
      }
    }
    const child = spawn(command, [...args], {
      cwd: config.cwd,
      env,
      detached: process.platform !== "win32",
      stdio: [config.stdin !== undefined ? "pipe" : "ignore", "pipe", "pipe"],
    });
    const cmdLine = [command, ...args].join(" ");
    return new RunningProcess(cmdLine, child, { kind: "live", config });
  }

  /** @internal */
  static _faked(
    commandLine: string,
    result?: ProcessResult,
    error?: Error,
    requireSuccess = false,
  ): RunningProcess {
    return new RunningProcess(commandLine, undefined, {
      kind: "faked",
      result,
      error,
      requireSuccess,
    });
  }

  get pid(): number | undefined {
    return this.child?.pid;
  }

  get isAlive(): boolean {
    return this.alive && !this.settled;
  }

  /**
   * Resolves `true` as soon as any captured or upcoming output chunk matches `predicate`,
   * or `false` if the process exits or `timeoutMs` elapses first.
   */
  waitUntil(predicate: (output: string) => boolean, timeoutMs = 5_000): Promise<boolean> {
    for (const chunk of this.chunks) {
      if (predicate(chunk)) return Promise.resolve(true);
    }
    const combined = this.chunks.join("");
    if (combined && predicate(combined)) return Promise.resolve(true);
    if (!this.isAlive) return Promise.resolve(false);

    return new Promise<boolean>((resolve) => {
      let finished = false;
      const done = (matched: boolean) => {
        if (finished) return;
        finished = true;
        clearTimeout(timer);
        this.chunkListeners.delete(onChunk);
        resolve(matched);
      };

      const onChunk = (chunk: string) => {
        if (predicate(chunk) || predicate(this.chunks.join(""))) {
          done(true);
        }
      };

      const timer = setTimeout(() => done(false), Math.max(1, timeoutMs));
      timer.unref?.();

      this.chunkListeners.add(onChunk);
      this.resultPromise.then(
        () => done(false),
        () => done(false),
      );
    });
  }

  /** Gracefully stops the process (`SIGTERM`), escalating to `SIGKILL` after `graceMs`. */
  async stop(graceMs = 2_000): Promise<ProcessResult> {
    if (!this.child || !this.isAlive) {
      try {
        return await this.resultPromise;
      } catch (err) {
        if (err instanceof ProcessFailedError || err instanceof ProcessTimeoutError) {
          return err.result;
        }
        throw err;
      }
    }

    const killGroupOrProc = (sig: NodeJS.Signals) => {
      if (process.platform !== "win32" && this.child?.pid) {
        try {
          process.kill(-this.child.pid, sig);
          return;
        } catch {
          // Fallback
        }
      }
      try {
        this.child?.kill(sig);
      } catch {
        // Ignore
      }
    };

    killGroupOrProc("SIGTERM");

    const killTimer = setTimeout(() => {
      if (this.isAlive) {
        killGroupOrProc("SIGKILL");
      }
    }, Math.max(1, graceMs));
    killTimer.unref?.();

    try {
      return await this.resultPromise;
    } catch (err) {
      if (err instanceof ProcessFailedError || err instanceof ProcessTimeoutError) {
        return err.result;
      }
      throw err;
    } finally {
      clearTimeout(killTimer);
    }
  }

  /** Waits for the process to exit and returns its `ProcessResult` (or throws on timeout / `ensureSuccessful`). */
  waitForResult(): Promise<ProcessResult> {
    return this.resultPromise;
  }
}

/**
 * Fluent external process runner supporting working directory, env overrides/unsets, stdin,
 * total & idle timeouts, streaming `onOutput`, `ensureSuccessful`, `quietly`, and async `start()`.
 */
export class ProcessRunner {
  private readonly cfg: ProcessRunnerConfig;

  constructor(config?: Partial<ProcessRunnerConfig>) {
    this.cfg = {
      cwd: config?.cwd,
      env: config?.env ? { ...config.env } : undefined,
      unsetEnvKeys: config?.unsetEnvKeys ? [...config.unsetEnvKeys] : undefined,
      stdin: config?.stdin,
      timeoutMs: config?.timeoutMs,
      idleTimeoutMs: config?.idleTimeoutMs,
      outputHandler: config?.outputHandler,
      requireSuccess: config?.requireSuccess ?? false,
      quiet: config?.quiet ?? false,
    };
  }

  private clone(patch: Partial<ProcessRunnerConfig>): ProcessRunner {
    return new ProcessRunner({ ...this.cfg, ...patch });
  }

  dir(cwd: string): ProcessRunner {
    return this.clone({ cwd });
  }

  env(vars: Record<string, string>): ProcessRunner {
    return this.clone({ env: { ...(this.cfg.env ?? {}), ...vars } });
  }

  unsetEnv(...keys: string[]): ProcessRunner {
    return this.clone({ unsetEnvKeys: [...(this.cfg.unsetEnvKeys ?? []), ...keys] });
  }

  input(data: string | Uint8Array): ProcessRunner {
    return this.clone({ stdin: data });
  }

  timeout(ms: number): ProcessRunner {
    return this.clone({ timeoutMs: ms });
  }

  idleTimeout(ms: number): ProcessRunner {
    return this.clone({ idleTimeoutMs: ms });
  }

  onOutput(handler: ProcessOutputHandler): ProcessRunner {
    return this.clone({ outputHandler: handler });
  }

  ensureSuccessful(ensure = true): ProcessRunner {
    return this.clone({ requireSuccess: ensure });
  }

  quietly(quiet = true): ProcessRunner {
    return this.clone({ quiet });
  }

  /** Spawns the process asynchronously and returns a `RunningProcess` handle. */
  start(command: string, args: readonly string[] = []): RunningProcess {
    return RunningProcess._spawn(command, args, this.cfg);
  }

  /** Runs a command to completion and returns its `ProcessResult`. */
  async run(command: string, args: readonly string[] = [], cwd?: string): Promise<ProcessResult> {
    const runner = cwd !== undefined ? this.dir(cwd) : this;
    return runner.start(command, args).waitForResult();
  }
}

export interface FakeProcessTimeout {
  readonly __tarvaFakeTimeout: true;
  readonly partial: ProcessResult;
  readonly idle: boolean;
}

export interface FakeProcessSequence {
  readonly __tarvaFakeSequence: true;
  readonly items: readonly FakeProcessResponse[];
}

export type FakeProcessResponse = Partial<ProcessResult> | FakeProcessTimeout | FakeProcessSequence;

function isFakeSequence(resp: FakeProcessResponse): resp is FakeProcessSequence {
  return "__tarvaFakeSequence" in resp && resp.__tarvaFakeSequence === true;
}

function isFakeTimeout(resp: FakeProcessResponse): resp is FakeProcessTimeout {
  return "__tarvaFakeTimeout" in resp && resp.__tarvaFakeTimeout === true;
}

function matchesProcessPattern(pattern: string, fullCommand: string): boolean {
  if (pattern === "*") return true;
  if (pattern.includes("*")) {
    const escaped = pattern.replace(/[.+?^${}()|[\]\\]/g, "\\$&").replace(/\*/g, ".*");
    return new RegExp(`^${escaped}$`).test(fullCommand);
  }
  return fullCommand.startsWith(pattern);
}

interface ProcessFakeRule {
  readonly pattern: string;
  readonly response: FakeProcessResponse;
  index: number;
}

export class ProcessFake {
  readonly ran: Array<{ readonly command: string; readonly args: readonly string[] }> = [];
  private readonly rules: ProcessFakeRule[] = [];
  private preventStrays = false;

  static sequence(...responses: FakeProcessResponse[]): FakeProcessSequence {
    return { __tarvaFakeSequence: true, items: responses };
  }

  static timedOut(partial: Partial<ProcessResult> & { idle?: boolean } = {}): FakeProcessTimeout {
    return {
      __tarvaFakeTimeout: true,
      idle: partial.idle ?? false,
      partial: {
        exitCode: partial.exitCode ?? -1,
        stdout: partial.stdout ?? "",
        stderr: partial.stderr ?? "",
        successful: false,
        timedOut: true,
      },
    };
  }

  stub(commandPrefix: string, result: FakeProcessResponse): this {
    this.rules.push({ pattern: commandPrefix, response: result, index: 0 });
    return this;
  }

  /** Registers an ordered sequence of responses for `commandPattern`. */
  sequence(commandPattern: string, responses: readonly FakeProcessResponse[]): this {
    this.rules.push({
      pattern: commandPattern,
      response: ProcessFake.sequence(...responses),
      index: 0,
    });
    return this;
  }

  /** Registers a simulated timeout error for `commandPattern`. */
  timedOut(commandPattern: string, partial: Partial<ProcessResult> & { idle?: boolean } = {}): this {
    this.rules.push({
      pattern: commandPattern,
      response: ProcessFake.timedOut(partial),
      index: 0,
    });
    return this;
  }

  /** Causes any unstubbed process invocation to throw `StrayProcessError`. */
  preventStrayProcesses(prevent = true): this {
    this.preventStrays = prevent;
    return this;
  }

  private resolveRule(rule: ProcessFakeRule, fullCommand: string): ProcessResult {
    const evalResponse = (resp: FakeProcessResponse): ProcessResult => {
      if (isFakeSequence(resp)) {
        if (resp.items.length === 0) {
          return { exitCode: 0, stdout: "", stderr: "", successful: true, timedOut: false };
        }
        const idx = Math.min(rule.index, resp.items.length - 1);
        rule.index++;
        return evalResponse(resp.items[idx]!);
      }
      if (isFakeTimeout(resp)) {
        throw new ProcessTimeoutError(resp.partial, resp.idle, fullCommand);
      }
      const exitCode = resp.exitCode ?? 0;
      return {
        exitCode,
        stdout: resp.stdout ?? "",
        stderr: resp.stderr ?? "",
        successful: exitCode === 0,
        timedOut: false,
      };
    };
    return evalResponse(rule.response);
  }

  start(command: string, args: readonly string[] = []): RunningProcess {
    const full = [command, ...args].join(" ");
    for (const rule of this.rules) {
      if (matchesProcessPattern(rule.pattern, full)) {
        this.ran.push({ command, args: [...args] });
        try {
          const res = this.resolveRule(rule, full);
          return RunningProcess._faked(full, res);
        } catch (err) {
          return RunningProcess._faked(full, undefined, err instanceof Error ? err : new Error(String(err)));
        }
      }
    }
    if (this.preventStrays) {
      return RunningProcess._faked(full, undefined, new StrayProcessError(full));
    }
    this.ran.push({ command, args: [...args] });
    return RunningProcess._faked(full, {
      exitCode: 0,
      stdout: "",
      stderr: "",
      successful: true,
      timedOut: false,
    });
  }

  async run(command: string, args: readonly string[] = []): Promise<ProcessResult> {
    const full = [command, ...args].join(" ");
    for (const rule of this.rules) {
      if (matchesProcessPattern(rule.pattern, full)) {
        this.ran.push({ command, args: [...args] });
        return this.resolveRule(rule, full);
      }
    }
    if (this.preventStrays) {
      throw new StrayProcessError(full);
    }
    this.ran.push({ command, args: [...args] });
    return { exitCode: 0, stdout: "", stderr: "", successful: true, timedOut: false };
  }

  private countMatches(
    commandOrPredicate: string | ((command: string, args: readonly string[]) => boolean),
  ): number {
    if (typeof commandOrPredicate === "function") {
      return this.ran.filter((r) => commandOrPredicate(r.command, r.args)).length;
    }
    return this.ran.filter((r) => {
      const full = [r.command, ...r.args].join(" ");
      return full === commandOrPredicate || matchesProcessPattern(commandOrPredicate, full);
    }).length;
  }

  assertRan(
    commandOrPredicate: string | ((command: string, args: readonly string[]) => boolean),
  ): this {
    if (this.countMatches(commandOrPredicate) === 0) {
      const desc = typeof commandOrPredicate === "string" ? `"${commandOrPredicate}"` : "matching predicate";
      throw new Error(`Expected process ${desc} to have run, but it did not.`);
    }
    return this;
  }

  assertNotRan(
    commandOrPredicate: string | ((command: string, args: readonly string[]) => boolean),
  ): this {
    return this.assertRanTimes(commandOrPredicate, 0);
  }

  assertRanTimes(
    commandOrPredicate: string | ((command: string, args: readonly string[]) => boolean),
    times: number,
  ): this {
    const count = this.countMatches(commandOrPredicate);
    if (count !== times) {
      const desc = typeof commandOrPredicate === "string" ? `"${commandOrPredicate}"` : "matching predicate";
      throw new Error(`Expected process ${desc} to run ${times} time(s), got ${count}.`);
    }
    return this;
  }

  assertNothingRan(): this {
    if (this.ran.length > 0) {
      const cmds = this.ran.map((r) => [r.command, ...r.args].join(" ")).join(", ");
      throw new Error(`Expected no processes to have run, but saw: [${cmds}].`);
    }
    return this;
  }

  reset(): void {
    this.ran.length = 0;
    for (const rule of this.rules) rule.index = 0;
  }
}
