import { readFile, realpath, stat } from "node:fs/promises";
import path from "node:path";
import { serveBytesWithRange, serveFileWithRange } from "./production.js";
import type { Middleware, TarvaRequest } from "./types.js";
import { TarvaResponse } from "./types.js";

const DEFAULT_MAX_CACHED_FILE = 2 * 1024 * 1024;
const DEFAULT_MAX_CACHED_TOTAL = 32 * 1024 * 1024;
const DEFAULT_IMMUTABLE_CACHE_CONTROL = "public, max-age=31536000, immutable";

export interface PublicFilesOptions {
  /** Root directory containing static assets to serve. */
  readonly root: string;
  /** Optional URL prefix stripped before resolving files (e.g. `"/static"`). Defaults to `""`. */
  readonly prefix?: string;
  /** Path prefixes receiving immutable `Cache-Control` (default: `["/build/assets/"]`). */
  readonly immutablePrefixes?: readonly string[];
  /** `Cache-Control` value for immutable assets (default: `"public, max-age=31536000, immutable"`). */
  readonly immutableCacheControl?: string;
  /** Optional default `Cache-Control` for non-immutable assets. */
  readonly cacheControl?: string;
  /** Largest file kept in memory (default: 2 MiB). Larger ones are sent from disk each time. */
  readonly maxCachedFileBytes?: number;
  /** Maximum total bytes kept in memory cache (default: 32 MiB). */
  readonly maxCachedTotalBytes?: number;
  /** Index filename served for directory requests (default: `"index.html"`, or `false` to disable). */
  readonly indexFile?: string | false;
}

interface CachedFile {
  readonly content: Uint8Array;
  readonly mtimeMs: number;
  readonly size: number;
}

const MIME_TYPES: Readonly<Record<string, string>> = {
  js: "text/javascript; charset=utf-8",
  mjs: "text/javascript; charset=utf-8",
  cjs: "text/javascript; charset=utf-8",
  css: "text/css; charset=utf-8",
  html: "text/html; charset=utf-8",
  htm: "text/html; charset=utf-8",
  json: "application/json",
  map: "application/json",
  webmanifest: "application/manifest+json",
  txt: "text/plain; charset=utf-8",
  csv: "text/csv; charset=utf-8",
  xml: "application/xml",
  svg: "image/svg+xml",
  png: "image/png",
  jpg: "image/jpeg",
  jpeg: "image/jpeg",
  gif: "image/gif",
  webp: "image/webp",
  avif: "image/avif",
  ico: "image/x-icon",
  woff2: "font/woff2",
  woff: "font/woff",
  ttf: "font/ttf",
  otf: "font/otf",
  wasm: "application/wasm",
  pdf: "application/pdf",
  mp4: "video/mp4",
  webm: "video/webm",
  mp3: "audio/mpeg",
};

function detectContentType(filePath: string): string {
  const dot = filePath.lastIndexOf(".");
  if (dot < 0 || dot === filePath.length - 1) return "application/octet-stream";
  const ext = filePath.slice(dot + 1).toLowerCase();
  return MIME_TYPES[ext] ?? "application/octet-stream";
}

function decodeRequestPath(rawPath: string): string | undefined {
  // Reject raw encoded traversal or backslash sequences before decoding as an extra defense layer.
  if (/%2f|%5c|%00/i.test(rawPath)) {
    return undefined;
  }
  try {
    return decodeURIComponent(rawPath);
  } catch {
    return undefined;
  }
}

/**
 * Validates that a decoded URL path is safe to resolve against a static root:
 * - starts with `/`
 * - contains no ASCII control characters, NUL, or backslashes
 * - contains no empty internal segments (`//`), `..`, or dot-led segments (`.env`, `.vite`, etc.)
 */
function isServablePath(decodedPath: string): boolean {
  if (decodedPath.length === 0 || decodedPath[0] !== "/") return false;
  if (decodedPath === "/") return true;

  let segmentStart = false;
  for (let i = 0; i < decodedPath.length; i++) {
    const code = decodedPath.charCodeAt(i);
    const ch = decodedPath[i]!;
    if (ch === "/") {
      if (segmentStart && i !== decodedPath.length - 1) {
        return false;
      }
      segmentStart = true;
      continue;
    }
    if (code < 0x20 || code === 0x7f || ch === "\\" || (segmentStart && ch === ".")) {
      return false;
    }
    segmentStart = false;
  }
  return true;
}

function matchesIfNoneMatch(ifNoneMatch: string | undefined, weakEtag: string): boolean {
  if (!ifNoneMatch) return false;
  const trimmed = ifNoneMatch.trim();
  if (trimmed === "*") return true;
  const bareTag = weakEtag.startsWith("W/") ? weakEtag.slice(2) : weakEtag;
  for (const part of trimmed.split(",")) {
    const token = part.trim();
    const normalized = token.startsWith("W/") ? token.slice(2) : token;
    if (normalized === bareTag) return true;
  }
  return false;
}

/**
 * Static asset server with path-traversal & dotfile protection, weak `ETag` + `304 Not Modified`,
 * RFC 9110 `ByteRanges` (`206`/`416`), MIME detection, bounded in-memory caching, and immutable
 * `Cache-Control` for `/build/assets/`.
 */
export class PublicFiles {
  private readonly rootPath: string;
  private readonly prefix: string;
  private readonly immutablePrefixes: readonly string[];
  private readonly immutableCacheControl: string;
  private readonly cacheControl?: string;
  private readonly maxCachedFileBytes: number;
  private readonly maxCachedTotalBytes: number;
  private readonly indexFile: string | false;
  private readonly cache = new Map<string, CachedFile>();
  private cachedTotalBytes = 0;
  private resolvedRootReal?: string;

  constructor(options: string | PublicFilesOptions) {
    const opts: PublicFilesOptions = typeof options === "string" ? { root: options } : options;
    this.rootPath = path.resolve(opts.root);
    this.prefix = opts.prefix ? `/${opts.prefix.replace(/^\/+|\/+$/g, "")}` : "";
    this.immutablePrefixes = opts.immutablePrefixes ?? ["/build/assets/"];
    this.immutableCacheControl = opts.immutableCacheControl ?? DEFAULT_IMMUTABLE_CACHE_CONTROL;
    this.cacheControl = opts.cacheControl;
    this.maxCachedFileBytes = opts.maxCachedFileBytes ?? DEFAULT_MAX_CACHED_FILE;
    this.maxCachedTotalBytes = opts.maxCachedTotalBytes ?? DEFAULT_MAX_CACHED_TOTAL;
    this.indexFile = opts.indexFile === undefined ? "index.html" : opts.indexFile;
  }

  async serve(request: TarvaRequest): Promise<TarvaResponse | undefined> {
    if (request.method !== "GET" && request.method !== "HEAD") {
      return undefined;
    }

    const decoded = decodeRequestPath(request.path);
    if (!decoded) return undefined;

    let relativeUrlPath = decoded;
    if (this.prefix) {
      if (relativeUrlPath === this.prefix) {
        relativeUrlPath = "/";
      } else if (relativeUrlPath.startsWith(`${this.prefix}/`)) {
        relativeUrlPath = relativeUrlPath.slice(this.prefix.length);
      } else {
        return undefined;
      }
    }

    if (!isServablePath(relativeUrlPath)) {
      return undefined;
    }

    const rel = relativeUrlPath.replace(/^\/+/, "");
    let candidate = path.resolve(this.rootPath, rel);
    if (candidate !== this.rootPath && !candidate.startsWith(this.rootPath + path.sep)) {
      return undefined;
    }

    try {
      let info = await stat(candidate);
      if (info.isDirectory()) {
        if (!this.indexFile) return undefined;
        candidate = path.resolve(candidate, this.indexFile);
        if (!candidate.startsWith(this.rootPath + path.sep)) {
          return undefined;
        }
        info = await stat(candidate);
      }
      if (!info.isFile()) {
        return undefined;
      }

      // Guard against symlinks escaping the public root directory.
      const realRoot = (this.resolvedRootReal ??= await realpath(this.rootPath));
      const realCandidate = await realpath(candidate);
      if (realCandidate !== realRoot && !realCandidate.startsWith(realRoot + path.sep)) {
        return undefined;
      }

      const mtimeMs = Math.floor(info.mtimeMs);
      const etag = `W/"${info.size.toString(16)}-${mtimeMs.toString(16)}"`;
      const lastModified = new Date(mtimeMs).toUTCString();
      const contentType = detectContentType(realCandidate);
      let res: TarvaResponse;
      if (matchesIfNoneMatch(request.header("if-none-match"), etag)) {
        res = TarvaResponse.status(304);
      } else if (info.size > this.maxCachedFileBytes) {
        res = await serveFileWithRange(request, realCandidate, contentType, { lastModified });
      } else {
        const content = await this.loadFile(realCandidate, mtimeMs, info.size);
        res = serveBytesWithRange(request, content, contentType, { lastModified });
      }

      res = res
        .withHeader("ETag", etag)
        .withHeader("Last-Modified", lastModified)
        .withHeader("X-Content-Type-Options", "nosniff");

      const isImmutable = this.immutablePrefixes.some(
        (p) => relativeUrlPath.startsWith(p) || decoded.startsWith(p),
      );
      if (isImmutable) {
        res = res.withHeader("Cache-Control", this.immutableCacheControl);
      } else if (this.cacheControl) {
        res = res.withHeader("Cache-Control", this.cacheControl);
      }

      return res;
    } catch {
      return undefined;
    }
  }

  middleware(): Middleware {
    return async (req, next) => {
      const served = await this.serve(req);
      if (served !== undefined) {
        return served;
      }
      return next(req);
    };
  }

  private async loadFile(filePath: string, mtimeMs: number, size: number): Promise<Uint8Array> {
    const cached = this.cache.get(filePath);
    if (cached && cached.mtimeMs === mtimeMs && cached.size === size) {
      return cached.content;
    }

    const buf = await readFile(filePath);
    const content = new Uint8Array(buf.buffer, buf.byteOffset, buf.byteLength);

    if (cached) {
      this.cachedTotalBytes -= cached.content.byteLength;
      this.cache.delete(filePath);
    }

    if (
      content.byteLength <= this.maxCachedFileBytes &&
      this.cachedTotalBytes + content.byteLength <= this.maxCachedTotalBytes
    ) {
      this.cache.set(filePath, { content, mtimeMs, size });
      this.cachedTotalBytes += content.byteLength;
    }

    return content;
  }
}

/**
 * Static asset middleware serving files from `options.root` (or a root directory path string).
 */
export function publicFiles(options: string | PublicFilesOptions): Middleware {
  return new PublicFiles(options).middleware();
}
