import { createHash } from "node:crypto";
import { existsSync, readFileSync, statSync } from "node:fs";
import path from "node:path";
import { Current, ServiceKey } from "@tarvajs/core";
import { escapeHtml, rawHtml, type SafeHtml } from "./html.js";

const CSP_NONCE_ATTR = "tarva.vite.csp_nonce";
const STYLE_EXTENSIONS = [".css", ".scss", ".sass", ".less", ".styl", ".pcss"] as const;

export class ViteException extends Error {
  constructor(message: string, options?: ErrorOptions) {
    super(message, options);
    this.name = "ViteException";
  }
}

export interface ViteChunk {
  readonly file: string;
  readonly css: readonly string[];
  readonly imports: readonly string[];
  readonly integrity: string;
}

interface LoadedManifest {
  readonly path: string;
  readonly mtimeMs: number;
  readonly size: number;
  readonly chunks: ReadonlyMap<string, ViteChunk>;
  readonly integrityByFile: ReadonlyMap<string, string>;
  readonly hash: string;
}

export interface ViteOptions {
  readonly publicDir?: string;
  readonly buildDirectory?: string;
  readonly hotFile?: string;
  readonly manifestPath?: string;
  readonly cspNonce?: string;
  readonly cache?: boolean;
}

function trimSlashes(dir: string): string {
  return dir.replace(/^\/+|\/+$/g, "");
}

function isStylePath(filePath: string): boolean {
  const lower = filePath.toLowerCase();
  return STYLE_EXTENSIONS.some((ext) => lower.endsWith(ext));
}

function addUnique(items: string[], item: string): void {
  if (!items.includes(item)) {
    items.push(item);
  }
}

function stringArray(value: unknown): string[] {
  if (!Array.isArray(value)) return [];
  return value.filter((item): item is string => typeof item === "string" && item.length > 0);
}

function formatAttributes(integrity: string, nonce: string): string {
  let attrs = "";
  if (integrity.length > 0) {
    attrs += ` integrity="${escapeHtml(integrity)}"`;
  }
  if (nonce.length > 0) {
    attrs += ` nonce="${escapeHtml(nonce)}"`;
  }
  return attrs;
}

/**
 * Vite asset integration for Tarva TypeScript (Bun + Node):
 * - Development HMR mode via `public/hot` (`tags(...entrypoints)` emits `@vite/client` + entry tags;
 *   `reactRefresh()` emits React Fast Refresh preamble).
 * - Production mode reading `.vite/manifest.json` (or `manifest.json`), recursively collecting
 *   imported CSS and `modulepreload` chunks, emitting `<link rel="stylesheet">`,
 *   `<link rel="modulepreload">`, and `<script type="module">` tags with optional CSP `nonce` and SRI `integrity`.
 * - Deterministic SHA-256 `version()` hash of the build manifest for Inertia asset versioning (`409` reloads).
 */
export class Vite {
  static readonly KEY = ServiceKey.create<Vite>("vite");

  private static readonly DEFAULT = new Vite();

  readonly publicDir: string;
  readonly buildDirectory: string;
  readonly hotFile: string;
  readonly cspNonce: string | undefined;
  private readonly explicitManifestPath: string | undefined;
  private readonly cacheEnabled: boolean;

  private hotRead = false;
  private cachedHotUrl: string | undefined;
  private loadedManifest: LoadedManifest | undefined;
  private loadFailure: ViteException | undefined;

  constructor(options: ViteOptions = {}) {
    this.publicDir = options.publicDir ?? "public";
    this.buildDirectory = trimSlashes(options.buildDirectory ?? "build");
    this.hotFile = options.hotFile ?? path.join(this.publicDir, "hot");
    this.explicitManifestPath = options.manifestPath;
    this.cspNonce = options.cspNonce;
    this.cacheEnabled = options.cache ?? false;
  }

  static of(publicDir: string, options: Omit<ViteOptions, "publicDir"> = {}): Vite {
    return new Vite({ ...options, publicDir });
  }

  static current(): Vite {
    return Vite.KEY.isBound() ? Vite.KEY.get() : Vite.DEFAULT;
  }

  /** Sets the request-scoped CSP nonce applied to `<script>` and `<link>` tags rendered by `Vite`. */
  static withCspNonce(nonce: string): void {
    Current.setRequestAttribute(CSP_NONCE_ATTR, nonce);
  }

  /** Returns the request-scoped CSP nonce set by `Vite.withCspNonce()`, or `""`. */
  static cspNonce(): string {
    return Current.requestAttribute<string>(CSP_NONCE_ATTR) ?? "";
  }

  /** Resolves the manifest path: explicit `manifestPath` if set, else `.vite/manifest.json` falling back to `manifest.json`. */
  get manifestPath(): string {
    if (this.explicitManifestPath) {
      return this.explicitManifestPath;
    }
    const buildDir = this.buildDirectory
      ? path.join(this.publicDir, this.buildDirectory)
      : this.publicDir;
    const vite5Manifest = path.join(buildDir, ".vite", "manifest.json");
    const legacyManifest = path.join(buildDir, "manifest.json");
    if (!existsSync(vite5Manifest) && existsSync(legacyManifest)) {
      return legacyManifest;
    }
    return vite5Manifest;
  }

  withBuildDirectory(buildDirectory: string): Vite {
    return new Vite({
      publicDir: this.publicDir,
      buildDirectory,
      hotFile: this.hotFile,
      manifestPath: this.explicitManifestPath,
      cspNonce: this.cspNonce,
      cache: this.cacheEnabled,
    });
  }

  withBuildDir(buildDirectory: string): Vite {
    return this.withBuildDirectory(buildDirectory);
  }

  withHotFile(hotFile: string): Vite {
    return new Vite({
      publicDir: this.publicDir,
      buildDirectory: this.buildDirectory,
      hotFile,
      manifestPath: this.explicitManifestPath,
      cspNonce: this.cspNonce,
      cache: this.cacheEnabled,
    });
  }

  withManifestPath(manifestPath: string): Vite {
    return new Vite({
      publicDir: this.publicDir,
      buildDirectory: this.buildDirectory,
      hotFile: this.hotFile,
      manifestPath,
      cspNonce: this.cspNonce,
      cache: this.cacheEnabled,
    });
  }

  /** Returns a new `Vite` instance configured with the given CSP `nonce` applied to emitted tags. */
  withCspNonce(nonce: string): Vite {
    return new Vite({
      publicDir: this.publicDir,
      buildDirectory: this.buildDirectory,
      hotFile: this.hotFile,
      manifestPath: this.explicitManifestPath,
      cspNonce: nonce,
      cache: this.cacheEnabled,
    });
  }

  withCache(enabled: boolean): Vite {
    return new Vite({
      publicDir: this.publicDir,
      buildDirectory: this.buildDirectory,
      hotFile: this.hotFile,
      manifestPath: this.explicitManifestPath,
      cspNonce: this.cspNonce,
      cache: enabled,
    });
  }

  /** Returns the Vite dev server base URL from `hotFile`, or `undefined` when not running hot. */
  hotUrl(): string | undefined {
    if (!this.cacheEnabled) {
      return this.readHotFile();
    }
    if (!this.hotRead) {
      this.cachedHotUrl = this.readHotFile();
      this.hotRead = true;
    }
    return this.cachedHotUrl;
  }

  isRunningHot(): boolean {
    return this.hotUrl() !== undefined;
  }

  /** Emits `<script>` and `<link>` tags for one or more Vite entrypoints (HMR in dev, manifest in prod). */
  tags(...entrypoints: (string | readonly string[])[]): SafeHtml {
    const entries: string[] = [];
    for (const arg of entrypoints) {
      if (Array.isArray(arg)) {
        for (const item of arg) entries.push(String(item));
      } else {
        entries.push(String(arg));
      }
    }

    const nonce = this.effectiveNonce();
    const hot = this.hotUrl();
    if (hot !== undefined) {
      const lines: string[] = [
        `<script type="module" src="${escapeHtml(`${hot}/@vite/client`)}"${formatAttributes("", nonce)}></script>`,
      ];
      for (const rawEntry of entries) {
        const entry = rawEntry.replace(/^\/+/, "");
        const url = `${hot}/${entry}`;
        if (isStylePath(entry)) {
          lines.push(
            `<link rel="stylesheet" href="${escapeHtml(url)}"${formatAttributes("", nonce)}>`,
          );
        } else {
          lines.push(
            `<script type="module" src="${escapeHtml(url)}"${formatAttributes("", nonce)}></script>`,
          );
        }
      }
      return rawHtml(lines.join("\n"));
    }

    const manifest = this.loadManifest();
    const stylesheets: string[] = [];
    const preloads: string[] = [];
    const scripts: string[] = [];

    for (const rawEntry of entries) {
      const entry = rawEntry.replace(/^\/+/, "");
      const chunk = manifest.chunks.get(entry);
      if (!chunk) {
        throw new ViteException(
          `Entry '${entry}' is not present in Vite manifest '${manifest.path}': add it to Vite's build input and rebuild.`,
        );
      }
      this.collectChunkAssets(manifest, entry, new Set<string>(), stylesheets, preloads);
      addUnique(isStylePath(chunk.file) ? stylesheets : scripts, chunk.file);
    }

    const lines: string[] = [];
    for (const file of stylesheets) {
      const integrity = manifest.integrityByFile.get(file) ?? "";
      lines.push(
        `<link rel="stylesheet" href="${escapeHtml(this.buildUrl(file))}"${formatAttributes(integrity, nonce)}>`,
      );
    }
    for (const file of preloads) {
      if (scripts.includes(file)) continue;
      const integrity = manifest.integrityByFile.get(file) ?? "";
      lines.push(
        `<link rel="modulepreload" href="${escapeHtml(this.buildUrl(file))}"${formatAttributes(integrity, nonce)}>`,
      );
    }
    for (const file of scripts) {
      const integrity = manifest.integrityByFile.get(file) ?? "";
      lines.push(
        `<script type="module" src="${escapeHtml(this.buildUrl(file))}"${formatAttributes(integrity, nonce)}></script>`,
      );
    }
    return rawHtml(lines.join("\n"));
  }

  /** Emits the React Fast Refresh preamble script when running against Vite's dev server, or empty HTML in production. */
  reactRefresh(): SafeHtml {
    const hot = this.hotUrl();
    if (hot === undefined) {
      return rawHtml("");
    }
    const nonce = this.effectiveNonce();
    const attrs = formatAttributes("", nonce);
    const escapedHot = escapeHtml(hot);
    return rawHtml(
      `<script type="module"${attrs}>
import RefreshRuntime from '${escapedHot}/@react-refresh'
RefreshRuntime.injectIntoGlobalHook(window)
window.$RefreshReg$ = () => {}
window.$RefreshSig$ = () => (type) => type
window.__vite_plugin_react_preamble_installed__ = true
</script>`,
    );
  }

  /** Resolves the public URL of an entry or static asset processed by Vite. */
  asset(entry: string): string {
    const key = entry.replace(/^\/+/, "");
    const hot = this.hotUrl();
    if (hot !== undefined) {
      return `${hot}/${key}`;
    }
    const manifest = this.loadManifest();
    const chunk = manifest.chunks.get(key);
    if (!chunk) {
      throw new ViteException(
        `Asset '${key}' is not present in Vite manifest '${manifest.path}': ensure it is referenced and rebuilt.`,
      );
    }
    return this.buildUrl(chunk.file);
  }

  /** Returns the deterministic SHA-256 hex hash of the build manifest file bytes. Throws if manifest is missing. */
  manifestHash(): string {
    return this.loadManifest().hash;
  }

  /**
   * Returns the deterministic SHA-256 hex hash of the build manifest for Inertia asset versioning
   * (`409` reloads), or `""` when no manifest exists (e.g. while running the Vite dev server).
   */
  version(): string {
    try {
      return this.loadManifest().hash;
    } catch (err) {
      if (err instanceof ViteException) {
        return "";
      }
      throw err;
    }
  }

  private effectiveNonce(): string {
    return this.cspNonce || Vite.cspNonce();
  }

  private buildUrl(file: string): string {
    const cleanFile = file.replace(/^\/+/, "");
    return this.buildDirectory ? `/${this.buildDirectory}/${cleanFile}` : `/${cleanFile}`;
  }

  private readHotFile(): string | undefined {
    try {
      const raw = readFileSync(this.hotFile, "utf8").trim().replace(/\/+$/, "");
      return raw.length > 0 ? raw : undefined;
    } catch {
      return undefined;
    }
  }

  private loadManifest(): LoadedManifest {
    if (this.cacheEnabled) {
      if (this.loadedManifest) return this.loadedManifest;
      if (this.loadFailure) throw this.loadFailure;
    }

    const resolvedPath = this.manifestPath;
    let stat: { mtimeMs: number; size: number };
    try {
      stat = statSync(resolvedPath);
    } catch (err) {
      const failure = new ViteException(
        `Vite manifest not found at '${resolvedPath}': run 'vite build' or start the dev server.`,
        { cause: err },
      );
      if (this.cacheEnabled) this.loadFailure = failure;
      throw failure;
    }

    if (
      this.loadedManifest &&
      this.loadedManifest.path === resolvedPath &&
      this.loadedManifest.mtimeMs === stat.mtimeMs &&
      this.loadedManifest.size === stat.size
    ) {
      return this.loadedManifest;
    }

    let rawBytes: Buffer;
    try {
      rawBytes = readFileSync(resolvedPath);
    } catch (err) {
      const failure = new ViteException(`Failed to read Vite manifest at '${resolvedPath}'.`, {
        cause: err,
      });
      if (this.cacheEnabled) this.loadFailure = failure;
      throw failure;
    }

    let parsed: unknown;
    try {
      parsed = JSON.parse(rawBytes.toString("utf8"));
    } catch (err) {
      const failure = new ViteException(`Invalid JSON in Vite manifest '${resolvedPath}'.`, {
        cause: err,
      });
      if (this.cacheEnabled) this.loadFailure = failure;
      throw failure;
    }

    if (parsed === null || typeof parsed !== "object" || Array.isArray(parsed)) {
      const failure = new ViteException(
        `Invalid Vite manifest '${resolvedPath}': root value must be a JSON object.`,
      );
      if (this.cacheEnabled) this.loadFailure = failure;
      throw failure;
    }

    const chunks = new Map<string, ViteChunk>();
    const integrityByFile = new Map<string, string>();

    for (const [key, entry] of Object.entries(parsed as Record<string, unknown>)) {
      if (entry === null || typeof entry !== "object" || Array.isArray(entry)) continue;
      const obj = entry as Record<string, unknown>;
      const file = typeof obj["file"] === "string" ? obj["file"] : "";
      if (!file) continue;
      const css = stringArray(obj["css"]);
      const imports = stringArray(obj["imports"]);
      const integrity = typeof obj["integrity"] === "string" ? obj["integrity"] : "";
      chunks.set(key, { file, css, imports, integrity });
      if (integrity) {
        integrityByFile.set(file, integrity);
      }
    }

    const hash = createHash("sha256").update(rawBytes).digest("hex");
    const manifest: LoadedManifest = {
      path: resolvedPath,
      mtimeMs: stat.mtimeMs,
      size: stat.size,
      chunks,
      integrityByFile,
      hash,
    };
    this.loadedManifest = manifest;
    return manifest;
  }

  private collectChunkAssets(
    manifest: LoadedManifest,
    key: string,
    visited: Set<string>,
    stylesheets: string[],
    preloads: string[],
  ): void {
    if (visited.has(key)) return;
    visited.add(key);

    const chunk = manifest.chunks.get(key);
    if (!chunk) return;

    // Collect imported chunks first so imported styles precede the entry's own CSS in cascade order.
    for (const importedKey of chunk.imports) {
      const dep = manifest.chunks.get(importedKey);
      if (dep) {
        addUnique(preloads, dep.file);
      }
      this.collectChunkAssets(manifest, importedKey, visited, stylesheets, preloads);
    }

    for (const cssFile of chunk.css) {
      addUnique(stylesheets, cssFile);
    }
  }
}
