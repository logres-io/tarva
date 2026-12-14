import { createHash, randomBytes } from "node:crypto";
import { readFileSync } from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { HttpException, SeroniResponse, type Router, type SeroniRequest } from "@seroni/core";

export interface UiAssetEntry {
  readonly name: string;
  readonly contentType: string;
  readonly bytes: Uint8Array;
  readonly etag: string;
}

const ASSET_TYPES: Record<string, string> = {
  "kit.css": "text/css; charset=utf-8",
  "datastar.js": "application/javascript; charset=utf-8",
  "lucide-sprite.svg": "image/svg+xml; charset=utf-8",
  "fc-diagram.js": "application/javascript; charset=utf-8",
};

const HERE = path.dirname(fileURLToPath(import.meta.url));
export const UI_ASSETS_DIR = path.resolve(HERE, "..", "assets");

const DEFAULT_PREFIX = "/_seroni/ui";
const cache = new Map<string, UiAssetEntry>();

export const UiAssets = {
  prefix: DEFAULT_PREFIX,

  get(fileName: string): UiAssetEntry | undefined {
    const contentType = ASSET_TYPES[fileName];
    if (!contentType) return undefined;
    let entry = cache.get(fileName);
    if (!entry) {
      const fullPath = path.join(UI_ASSETS_DIR, fileName);
      const bytes = new Uint8Array(readFileSync(fullPath));
      const hash = createHash("sha256").update(bytes).digest("hex").slice(0, 16);
      entry = { name: fileName, contentType, bytes, etag: `"${hash}"` };
      cache.set(fileName, entry);
    }
    return entry;
  },

  url(fileName: string): string {
    const entry = UiAssets.get(fileName);
    const v = entry ? entry.etag.replace(/"/g, "") : "1";
    return `${DEFAULT_PREFIX}/${fileName}?v=${v}`;
  },

  mount(router: Router, prefix: string = DEFAULT_PREFIX): void {
    router.get(`${prefix}/{file}`, (req: SeroniRequest) => {
      const file = req.param("file") ?? "";
      const asset = UiAssets.get(file);
      if (!asset) throw HttpException.notFound(`UI asset not found: ${file}`);
      if (req.header("if-none-match") === asset.etag) {
        return new SeroniResponse(304, [{ name: "ETag", value: asset.etag }], { kind: "empty" });
      }
      return new SeroniResponse(
        200,
        [
          { name: "Content-Type", value: asset.contentType },
          { name: "ETag", value: asset.etag },
          { name: "Cache-Control", value: "public, max-age=31536000, immutable" },
        ],
        { kind: "bytes", bytes: asset.bytes },
      );
    });
  },
} as const;

/** Content-Security-Policy helper tailored for Datastar 1.0.5 server-rendered views. */
export const ViewCsp = {
  generateNonce(): string {
    return randomBytes(16).toString("base64");
  },

  headerValue(nonce?: string): string {
    const scriptSrc = nonce
      ? `'self' 'nonce-${nonce}' 'unsafe-eval'`
      : `'self' 'unsafe-eval'`;
    return [
      "default-src 'self'",
      `script-src ${scriptSrc}`,
      "style-src 'self' 'unsafe-inline'",
      "img-src 'self' data:",
      "connect-src 'self'",
      "frame-ancestors 'none'",
    ].join("; ");
  },

  apply(res: SeroniResponse, nonce?: string): SeroniResponse {
    return res.withHeader("Content-Security-Policy", ViewCsp.headerValue(nonce));
  },
} as const;
