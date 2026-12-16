import { randomBytes } from "node:crypto";
import { deflateSync } from "node:zlib";

const UTF8_ENCODER = new TextEncoder();
const UTF8_DECODER = new TextDecoder("utf-8", { fatal: true });
const UTF8_LOSSY_DECODER = new TextDecoder();

export interface UploadStorageDisk {
  put(filePath: string, data: Uint8Array | string): void | Promise<void>;
}

export interface ParsedMultipartData {
  readonly fields: Readonly<Record<string, readonly string[]>>;
  readonly files: Readonly<Record<string, readonly UploadedFile[]>>;
}

const EXTENSION_MIME_MAP: Readonly<Record<string, string>> = {
  png: "image/png",
  jpg: "image/jpeg",
  jpeg: "image/jpeg",
  gif: "image/gif",
  webp: "image/webp",
  bmp: "image/bmp",
  svg: "image/svg+xml",
  pdf: "application/pdf",
  zip: "application/zip",
  gz: "application/gzip",
  txt: "text/plain",
  csv: "text/csv",
  json: "application/json",
  xml: "application/xml",
  html: "text/html",
  htm: "text/html",
  css: "text/css",
  js: "text/javascript",
};

const TEXT_SAFE_CLIENT_MIMES = new Set([
  "text/plain",
  "text/csv",
  "text/html",
  "text/css",
  "text/javascript",
  "text/xml",
  "text/markdown",
  "application/json",
  "application/xml",
  "application/csv",
  "image/svg+xml",
]);

function normalizeMime(raw: string | undefined): string {
  if (!raw) return "";
  const semi = raw.indexOf(";");
  return (semi >= 0 ? raw.slice(0, semi) : raw).trim().toLowerCase();
}

function basenameOf(name: string): string {
  const slash = Math.max(name.lastIndexOf("/"), name.lastIndexOf("\\"));
  return slash >= 0 ? name.slice(slash + 1) : name;
}

function extensionOf(name: string): string {
  const clean = basenameOf(name);
  const dot = clean.lastIndexOf(".");
  if (dot <= 0 || dot === clean.length - 1) return "";
  return clean.slice(dot + 1).toLowerCase();
}

/**
 * Sniffs MIME type from magic bytes for PNG, JPEG, GIF, WebP, BMP, SVG, PDF, ZIP, GZIP, and UTF-8 text.
 */
export function sniffMimeType(data: Uint8Array): string | undefined {
  const n = data.byteLength;
  if (
    n >= 8 &&
    data[0] === 0x89 &&
    data[1] === 0x50 &&
    data[2] === 0x4e &&
    data[3] === 0x47 &&
    data[4] === 0x0d &&
    data[5] === 0x0a &&
    data[6] === 0x1a &&
    data[7] === 0x0a
  ) {
    return "image/png";
  }
  if (n >= 3 && data[0] === 0xff && data[1] === 0xd8 && data[2] === 0xff) {
    return "image/jpeg";
  }
  if (
    n >= 6 &&
    data[0] === 0x47 && // G
    data[1] === 0x49 && // I
    data[2] === 0x46 && // F
    data[3] === 0x38 && // 8
    (data[4] === 0x37 || data[4] === 0x39) && // 7 or 9
    data[5] === 0x61 // a
  ) {
    return "image/gif";
  }
  if (
    n >= 12 &&
    data[0] === 0x52 && // R
    data[1] === 0x49 && // I
    data[2] === 0x46 && // F
    data[3] === 0x46 && // F
    data[8] === 0x57 && // W
    data[9] === 0x45 && // E
    data[10] === 0x42 && // B
    data[11] === 0x50 // P
  ) {
    return "image/webp";
  }
  if (n >= 2 && data[0] === 0x42 && data[1] === 0x4d) {
    return "image/bmp";
  }
  if (
    n >= 5 &&
    data[0] === 0x25 && // %
    data[1] === 0x50 && // P
    data[2] === 0x44 && // D
    data[3] === 0x46 && // F
    data[4] === 0x2d // -
  ) {
    return "application/pdf";
  }
  if (
    n >= 4 &&
    data[0] === 0x50 && // P
    data[1] === 0x4b && // K
    (data[2] === 0x03 || data[2] === 0x05 || data[2] === 0x07) &&
    (data[3] === 0x04 || data[3] === 0x06 || data[3] === 0x08)
  ) {
    return "application/zip";
  }
  if (n >= 2 && data[0] === 0x1f && data[1] === 0x8b) {
    return "application/gzip";
  }
  if (n >= 4) {
    const sample = data.subarray(0, Math.min(n, 512));
    try {
      const head = UTF8_DECODER.decode(sample).trimStart().toLowerCase();
      if (head.startsWith("<svg") || (head.startsWith("<?xml") && head.includes("<svg"))) {
        return "image/svg+xml";
      }
    } catch {
      // Not valid UTF-8 prefix
    }
  }
  if (n > 0 && isLikelyUtf8Text(data)) {
    return "text/plain";
  }
  return undefined;
}

function isLikelyUtf8Text(data: Uint8Array): boolean {
  const sampleLen = Math.min(data.byteLength, 8192);
  const sample = data.subarray(0, sampleLen);
  for (let i = 0; i < sampleLen; i++) {
    const b = sample[i]!;
    if (b === 0x00) return false;
    if (b < 0x20 && b !== 0x09 && b !== 0x0a && b !== 0x0d && b !== 0x0c) {
      return false;
    }
  }
  try {
    // Only decode the whole buffer if small, otherwise trim trailing partial UTF-8 bytes from sample.
    if (sampleLen === data.byteLength) {
      UTF8_DECODER.decode(sample);
    } else {
      let end = sampleLen;
      while (end > 0 && (sample[end - 1]! & 0xc0) === 0x80) {
        end--;
      }
      if (end > 0 && (sample[end - 1]! & 0x80) !== 0) {
        end--;
      }
      if (end > 0) {
        UTF8_DECODER.decode(sample.subarray(0, end));
      }
    }
    return true;
  } catch {
    return false;
  }
}

const CRC32_TABLE = (() => {
  const table = new Uint32Array(256);
  for (let n = 0; n < 256; n++) {
    let c = n;
    for (let k = 0; k < 8; k++) {
      c = (c & 1) !== 0 ? 0xedb88320 ^ (c >>> 1) : c >>> 1;
    }
    table[n] = c >>> 0;
  }
  return table;
})();

function crc32(buf: Uint8Array): number {
  let c = 0xffffffff;
  for (let i = 0; i < buf.length; i++) {
    c = CRC32_TABLE[(c ^ buf[i]!) & 0xff]! ^ (c >>> 8);
  }
  return (c ^ 0xffffffff) >>> 0;
}

function pngChunk(type: string, data: Uint8Array): Uint8Array {
  const out = new Uint8Array(12 + data.byteLength);
  const view = new DataView(out.buffer);
  view.setUint32(0, data.byteLength, false);
  out[4] = type.charCodeAt(0);
  out[5] = type.charCodeAt(1);
  out[6] = type.charCodeAt(2);
  out[7] = type.charCodeAt(3);
  out.set(data, 8);
  const crc = crc32(out.subarray(4, 8 + data.byteLength));
  view.setUint32(8 + data.byteLength, crc, false);
  return out;
}

function createMinimalPng(width: number, height: number): Uint8Array {
  const w = Math.max(1, Math.floor(width));
  const h = Math.max(1, Math.floor(height));

  const sig = new Uint8Array([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]);

  // IHDR: width(4), height(4), bitDepth=1, colorType=0 (grayscale), compression=0, filter=0, interlace=0
  const ihdrData = new Uint8Array(13);
  const ihdrView = new DataView(ihdrData.buffer);
  ihdrView.setUint32(0, w, false);
  ihdrView.setUint32(4, h, false);
  ihdrData[8] = 1; // 1-bit grayscale keeps pixel buffers tiny even for large dimensions
  ihdrData[9] = 0;
  ihdrData[10] = 0;
  ihdrData[11] = 0;
  ihdrData[12] = 0;

  const rowBytes = 1 + Math.ceil(w / 8);
  const maxRawBytes = 4 * 1024 * 1024;
  const rawLen = rowBytes * h <= maxRawBytes ? rowBytes * h : 2;
  const compressed = deflateSync(new Uint8Array(rawLen));

  const ihdr = pngChunk("IHDR", ihdrData);
  const idat = pngChunk("IDAT", new Uint8Array(compressed.buffer, compressed.byteOffset, compressed.byteLength));
  const iend = pngChunk("IEND", new Uint8Array(0));

  const out = new Uint8Array(sig.length + ihdr.length + idat.length + iend.length);
  let offset = 0;
  out.set(sig, offset);
  offset += sig.length;
  out.set(ihdr, offset);
  offset += ihdr.length;
  out.set(idat, offset);
  offset += idat.length;
  out.set(iend, offset);
  return out;
}

/**
 * A file uploaded in a `multipart/form-data` request (or synthetically generated for tests).
 *
 * Magic-byte MIME sniffing protects against spoofed client `Content-Type` headers.
 */
export class UploadedFile {
  readonly fieldName: string;
  readonly filename: string;
  readonly originalName: string;
  readonly clientMimeType: string;
  readonly mimeType: string;
  readonly size: number;
  readonly bytes: Uint8Array;

  constructor(options: {
    readonly fieldName?: string;
    readonly originalName: string;
    readonly bytes: Uint8Array;
    readonly mimeType?: string;
  }) {
    this.fieldName = options.fieldName ?? "file";
    this.originalName = options.originalName;
    this.filename = basenameOf(options.originalName);
    this.bytes = new Uint8Array(options.bytes);
    this.size = this.bytes.byteLength;
    this.clientMimeType = normalizeMime(options.mimeType) || "application/octet-stream";

    const sniffed = sniffMimeType(this.bytes);
    if (sniffed === "text/plain") {
      // Preserve specific text-compatible client MIME types (e.g. text/csv, application/json)
      // while rejecting spoofed binary/image client MIME types on plain text files.
      this.mimeType = TEXT_SAFE_CLIENT_MIMES.has(this.clientMimeType)
        ? this.clientMimeType
        : "text/plain";
    } else if (sniffed) {
      this.mimeType = sniffed;
    } else {
      this.mimeType = this.clientMimeType;
    }
  }

  /** Creates a synthetic uploaded file for tests (accepts bytes, string content, or byte size). */
  static fake(
    name: string,
    bytesOrSize: Uint8Array | string | number = 0,
    mimeType?: string,
    fieldName = "file",
  ): UploadedFile {
    let payload: Uint8Array;
    if (bytesOrSize instanceof Uint8Array) {
      payload = new Uint8Array(bytesOrSize);
    } else if (typeof bytesOrSize === "string") {
      payload = UTF8_ENCODER.encode(bytesOrSize);
    } else {
      const size = Math.max(0, Math.floor(bytesOrSize));
      payload = new Uint8Array(size);
      payload.fill(0x61); // 'a'
      const ext = extensionOf(name);
      if (ext === "pdf" && size >= 5) {
        payload.set(UTF8_ENCODER.encode("%PDF-"), 0);
      } else if (ext === "zip" && size >= 4) {
        payload.set([0x50, 0x4b, 0x03, 0x04], 0);
      } else if (ext === "png" && size >= 8) {
        payload.set([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a], 0);
      } else if ((ext === "jpg" || ext === "jpeg") && size >= 3) {
        payload.set([0xff, 0xd8, 0xff], 0);
      } else if (ext === "gif" && size >= 6) {
        payload.set(UTF8_ENCODER.encode("GIF89a"), 0);
      } else if (ext === "webp" && size >= 12) {
        payload.set(UTF8_ENCODER.encode("RIFF"), 0);
        payload.set(UTF8_ENCODER.encode("WEBP"), 8);
      }
    }
    const ext = extensionOf(name);
    const resolvedClientMime = mimeType ?? EXTENSION_MIME_MAP[ext] ?? "application/octet-stream";
    return new UploadedFile({
      fieldName,
      originalName: name,
      bytes: payload,
      mimeType: resolvedClientMime,
    });
  }

  /** Creates a spec-valid PNG test upload with the requested `width` x `height` dimensions. */
  static fakeImage(name: string, width = 10, height = 10, fieldName = "file"): UploadedFile {
    const png = createMinimalPng(width, height);
    return new UploadedFile({
      fieldName,
      originalName: name,
      bytes: png,
      mimeType: "image/png",
    });
  }

  isEmpty(): boolean {
    return this.size === 0;
  }

  detectedMimeType(): string {
    return this.mimeType;
  }

  isImage(): boolean {
    const sniffed = sniffMimeType(this.bytes);
    return sniffed !== undefined && sniffed.startsWith("image/");
  }

  extension(): string {
    return extensionOf(this.originalName);
  }

  hashName(pathPrefix?: string): string {
    const hex = randomBytes(20).toString("hex");
    const ext = this.extension();
    const base = ext ? `${hex}.${ext}` : hex;
    if (!pathPrefix) return base;
    const cleanPrefix = pathPrefix.trim().replace(/^\/+|\/+$/g, "");
    return cleanPrefix ? `${cleanPrefix}/${base}` : base;
  }

  text(): string {
    return UTF8_LOSSY_DECODER.decode(this.bytes);
  }

  async store(disk: UploadStorageDisk, dir = ""): Promise<string> {
    return this.storeAs(disk, dir, this.hashName());
  }

  async storeAs(disk: UploadStorageDisk, dir: string, name: string): Promise<string> {
    const cleanDir = dir.trim().replace(/^\/+|\/+$/g, "");
    const cleanName = name.trim().replace(/^\/+/, "");
    const target = cleanDir ? `${cleanDir}/${cleanName}` : cleanName;
    await disk.put(target, new Uint8Array(this.bytes));
    return target;
  }
}

export function isMultipartContentType(contentType: string | undefined): boolean {
  if (!contentType) return false;
  return contentType.toLowerCase().includes("multipart/form-data");
}

function extractBoundary(contentType: string): string | undefined {
  const match = /;\s*boundary=(?:"([^"]+)"|([^\s;]+))/i.exec(contentType);
  return match?.[1] ?? match?.[2];
}

function parseDispositionParams(headerValue: string): { name?: string; filename?: string } {
  const nameMatch = /(?:^|;)\s*name="([^"]*)"|(?:^|;)\s*name=([^\s;]+)/i.exec(headerValue);
  const filenameMatch = /(?:^|;)\s*filename="([^"]*)"|(?:^|;)\s*filename=([^\s;]+)/i.exec(
    headerValue,
  );
  return {
    name: nameMatch?.[1] ?? nameMatch?.[2],
    filename: filenameMatch?.[1] ?? filenameMatch?.[2],
  };
}

/**
 * Binary-safe RFC 2046 `multipart/form-data` parser operating directly on raw bytes.
 */
export function parseMultipartFormData(
  contentType: string | undefined,
  body: Uint8Array,
): ParsedMultipartData {
  const fields: Record<string, string[]> = {};
  const files: Record<string, UploadedFile[]> = {};

  if (!contentType || !isMultipartContentType(contentType) || body.byteLength === 0) {
    return { fields, files };
  }

  const boundary = extractBoundary(contentType);
  if (!boundary) {
    return { fields, files };
  }

  const buf = Buffer.from(body.buffer, body.byteOffset, body.byteLength);
  const delim = Buffer.from(`--${boundary}`, "utf8");
  const headerSepCrlf = Buffer.from("\r\n\r\n", "utf8");
  const headerSepLf = Buffer.from("\n\n", "utf8");

  let pos = buf.indexOf(delim);
  while (pos !== -1) {
    let partStart = pos + delim.length;
    if (partStart + 2 <= buf.length && buf[partStart] === 0x2d && buf[partStart + 1] === 0x2d) {
      // Closing boundary `--boundary--`
      break;
    }
    if (buf[partStart] === 0x0d && buf[partStart + 1] === 0x0a) {
      partStart += 2;
    } else if (buf[partStart] === 0x0a) {
      partStart += 1;
    }

    const nextPos = buf.indexOf(delim, partStart);
    if (nextPos === -1) break;

    let partEnd = nextPos;
    if (partEnd >= 2 && buf[partEnd - 2] === 0x0d && buf[partEnd - 1] === 0x0a) {
      partEnd -= 2;
    } else if (partEnd >= 1 && buf[partEnd - 1] === 0x0a) {
      partEnd -= 1;
    }

    const partBuf = buf.subarray(partStart, partEnd);
    let sepIdx = partBuf.indexOf(headerSepCrlf);
    let sepLen = 4;
    if (sepIdx === -1) {
      sepIdx = partBuf.indexOf(headerSepLf);
      sepLen = 2;
    }

    if (sepIdx !== -1) {
      const headerText = partBuf.subarray(0, sepIdx).toString("utf8");
      const contentBytes = new Uint8Array(partBuf.subarray(sepIdx + sepLen));

      let disposition = "";
      let partContentType = "";
      for (const rawLine of headerText.split(/\r?\n/)) {
        const colon = rawLine.indexOf(":");
        if (colon <= 0) continue;
        const hName = rawLine.slice(0, colon).trim().toLowerCase();
        const hVal = rawLine.slice(colon + 1).trim();
        if (hName === "content-disposition") disposition = hVal;
        else if (hName === "content-type") partContentType = hVal;
      }

      const { name, filename } = parseDispositionParams(disposition);
      if (name !== undefined) {
        if (filename !== undefined) {
          const uploaded = new UploadedFile({
            fieldName: name,
            originalName: filename,
            bytes: contentBytes,
            mimeType: partContentType || undefined,
          });
          (files[name] ??= []).push(uploaded);
        } else {
          (fields[name] ??= []).push(UTF8_LOSSY_DECODER.decode(contentBytes));
        }
      }
    }

    pos = nextPos;
  }

  return { fields, files };
}

/**
 * Encodes form fields and `UploadedFile`s into a binary-safe `multipart/form-data` payload.
 */
export function encodeMultipartFormData(
  fields: Record<string, string | number | boolean | readonly string[]> = {},
  files:
    | Record<string, UploadedFile | readonly UploadedFile[]>
    | readonly UploadedFile[] = {},
): { readonly contentType: string; readonly body: Uint8Array } {
  const boundary = `----TarvaBoundary${randomBytes(12).toString("hex")}`;
  const chunks: Uint8Array[] = [];
  const pushStr = (s: string) => chunks.push(UTF8_ENCODER.encode(s));

  for (const [name, rawVal] of Object.entries(fields)) {
    const vals = Array.isArray(rawVal) ? rawVal : [String(rawVal)];
    for (const val of vals) {
      pushStr(`--${boundary}\r\n`);
      pushStr(`Content-Disposition: form-data; name="${escapeMultipartHeader(name)}"\r\n\r\n`);
      pushStr(`${val}\r\n`);
    }
  }

  const pushFile = (fieldName: string, file: UploadedFile) => {
    pushStr(`--${boundary}\r\n`);
    pushStr(
      `Content-Disposition: form-data; name="${escapeMultipartHeader(fieldName)}"; filename="${escapeMultipartHeader(file.originalName)}"\r\n`,
    );
    pushStr(`Content-Type: ${file.clientMimeType || file.mimeType}\r\n\r\n`);
    chunks.push(file.bytes);
    pushStr("\r\n");
  };

  if (Array.isArray(files)) {
    for (const file of files) {
      pushFile(file.fieldName, file);
    }
  } else {
    for (const [fieldName, entry] of Object.entries(files)) {
      if (Array.isArray(entry)) {
        for (const file of entry) {
          pushFile(fieldName, file);
        }
      } else {
        pushFile(fieldName, entry as UploadedFile);
      }
    }
  }

  pushStr(`--${boundary}--\r\n`);

  let total = 0;
  for (const c of chunks) total += c.byteLength;
  const out = new Uint8Array(total);
  let offset = 0;
  for (const c of chunks) {
    out.set(c, offset);
    offset += c.byteLength;
  }

  return {
    contentType: `multipart/form-data; boundary=${boundary}`,
    body: out,
  };
}

function escapeMultipartHeader(value: string): string {
  return value.replace(/["\r\n]/g, "_");
}
