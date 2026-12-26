import { createHash } from "node:crypto";
import { mkdtemp, rm } from "node:fs/promises";
import { tmpdir } from "node:os";
import path from "node:path";
import { Current } from "@tarvajs/core";
import { presignAwsUrl, signAwsRequest, type AwsCredentials } from "./aws-sigv4.js";
import {
  LocalDisk,
  type ByteStreamInput,
  type StorageDisk,
  type StorageVisibility,
} from "./storage-mail.js";

export interface S3DiskOptions {
  readonly bucket: string;
  readonly region: string;
  readonly credentials: AwsCredentials;
  /** Custom S3-compatible endpoint (Cloudflare R2, MinIO, DigitalOcean Spaces). */
  readonly endpoint?: string;
  /** Force path-style URLs (`endpoint/bucket/key`) — default true when `endpoint` is set. */
  readonly pathStyle?: boolean;
  readonly prefix?: string;
  readonly fetchImpl?: typeof fetch;
}

export interface ObjectMetadata {
  readonly size: number;
  readonly contentType?: string;
  readonly etag?: string;
  readonly lastModified?: string;
}

const UTF8_ENC = new TextEncoder();
const UTF8_DEC = new TextDecoder();
const EVERYONE = "http://acs.amazonaws.com/groups/global/AllUsers";

/**
 * S3 / Cloudflare R2 / MinIO storage disk powered by pure-TypeScript AWS SigV4 + `fetch`.
 */
export class S3Disk implements StorageDisk {
  private readonly fetchFn: typeof fetch;
  private readonly pathStyle: boolean;

  constructor(private readonly opts: S3DiskOptions) {
    this.fetchFn = opts.fetchImpl ?? globalThis.fetch.bind(globalThis);
    this.pathStyle = opts.pathStyle ?? Boolean(opts.endpoint);
  }

  private normalizeKey(filePath: string): string {
    const clean = filePath.replace(/^\/+/, "");
    if (clean.includes("..")) {
      throw new Error(`Invalid S3 object key containing '..': "${filePath}"`);
    }
    const prefix = this.opts.prefix?.replace(/^\/+|\/+$/g, "");
    return prefix ? `${prefix}/${clean}` : clean;
  }

  private objectUrl(key?: string): string {
    const base = this.opts.endpoint
      ? this.opts.endpoint.replace(/\/+$/, "")
      : `https://${this.opts.bucket}.s3.${this.opts.region}.amazonaws.com`;
    const encodedKey = key
      ? key
          .split("/")
          .map((s) => encodeURIComponent(s))
          .join("/")
      : "";
    if (this.pathStyle) {
      return encodedKey
        ? `${base}/${encodeURIComponent(this.opts.bucket)}/${encodedKey}`
        : `${base}/${encodeURIComponent(this.opts.bucket)}`;
    }
    return encodedKey ? `${base}/${encodedKey}` : `${base}/`;
  }

  private now(): Date {
    return Current.hasApp() ? Current.app().clock.now() : new Date();
  }

  private async send(
    method: string,
    url: string,
    body?: Uint8Array | string,
    extraHeaders?: Record<string, string>,
  ): Promise<Response> {
    const headers = signAwsRequest({
      method,
      url,
      service: "s3",
      region: this.opts.region,
      credentials: this.opts.credentials,
      headers: extraHeaders,
      body,
      now: this.now(),
    });
    const fetchBody =
      body === undefined
        ? undefined
        : typeof body === "string"
          ? body
          : Buffer.from(body);
    return this.fetchFn(url, { method, headers, body: fetchBody });
  }

  async put(
    filePath: string,
    data: Uint8Array | string,
    contentType = "application/octet-stream",
  ): Promise<void> {
    const key = this.normalizeKey(filePath);
    const bytes = typeof data === "string" ? UTF8_ENC.encode(data) : data;
    const res = await this.send("PUT", this.objectUrl(key), bytes, {
      "content-type": contentType,
    });
    if (!res.ok) {
      throw new Error(`S3 PUT ${key} failed (${res.status}): ${await res.text()}`);
    }
  }

  /**
   * Uploads a stream without holding it in memory. S3 needs the length and a hash before the data,
   * so the stream goes to a temporary file first. S3 takes up to 5 GB in one upload.
   */
  async putStream(
    filePath: string,
    stream: ByteStreamInput,
    contentType = "application/octet-stream",
  ): Promise<void> {
    const key = this.normalizeKey(filePath);
    const dir = await mkdtemp(path.join(tmpdir(), "tarva-s3-"));
    try {
      const local = new LocalDisk(dir);
      const hash = createHash("sha256");
      const hashed = async function* (): AsyncGenerator<Uint8Array> {
        for await (const chunk of stream as AsyncIterable<Uint8Array>) {
          hash.update(chunk);
          yield chunk;
        }
      };
      await local.putStream("upload", hashed());
      const size = await local.size("upload");
      const url = this.objectUrl(key);
      const headers = signAwsRequest({
        method: "PUT",
        url,
        service: "s3",
        region: this.opts.region,
        credentials: this.opts.credentials,
        headers: { "content-type": contentType },
        payloadHash: hash.digest("hex"),
        now: this.now(),
      });
      // S3 insists on a Content-Length. A Blob of the file would set it, but Node.js reads the
      // whole Blob into memory.
      headers["content-length"] = String(size);
      const init: RequestInit & { duplex: "half" } = {
        method: "PUT",
        headers,
        body: await local.readStream("upload"),
        duplex: "half",
      };
      const res = await this.fetchFn(url, init);
      if (!res.ok) {
        throw new Error(`S3 PUT ${key} failed (${res.status}): ${await res.text()}`);
      }
    } finally {
      await rm(dir, { recursive: true, force: true });
    }
  }

  /** The object as it arrives from S3, or `undefined` when there is none. */
  async readStream(filePath: string): Promise<ReadableStream<Uint8Array> | undefined> {
    const key = this.normalizeKey(filePath);
    const res = await this.send("GET", this.objectUrl(key));
    if (res.status === 404) {
      await res.body?.cancel();
      return undefined;
    }
    if (!res.ok) {
      throw new Error(`S3 GET ${key} failed (${res.status}): ${await res.text()}`);
    }
    return res.body ?? new Blob([]).stream();
  }

  /**
   * `"public"` when the object's access control list lets everyone read it. Needs the
   * `s3:GetObjectAcl` permission, and fails on services without such lists, as Cloudflare R2.
   */
  async visibility(filePath: string): Promise<StorageVisibility> {
    const key = this.normalizeKey(filePath);
    const res = await this.send("GET", `${this.objectUrl(key)}?acl=`);
    if (res.status === 404) {
      throw new Error(`S3 object not found: "${filePath}"`);
    }
    if (!res.ok) {
      throw new Error(`S3 visibility of ${key} failed (${res.status}): ${await res.text()}`);
    }
    for (const [grant] of (await res.text()).matchAll(/<Grant>.*?<\/Grant>/gs)) {
      const permission = /<Permission>([^<]*)<\/Permission>/.exec(grant)?.[1];
      if (
        /<URI>([^<]*)<\/URI>/.exec(grant)?.[1] === EVERYONE &&
        (permission === "READ" || permission === "FULL_CONTROL")
      ) {
        return "public";
      }
    }
    return "private";
  }

  async setVisibility(filePath: string, visibility: StorageVisibility): Promise<void> {
    const key = this.normalizeKey(filePath);
    const res = await this.send("PUT", `${this.objectUrl(key)}?acl=`, "", {
      "x-amz-acl": visibility === "public" ? "public-read" : "private",
    });
    if (res.status === 404) {
      throw new Error(`S3 object not found: "${filePath}"`);
    }
    if (!res.ok) {
      throw new Error(`S3 setVisibility of ${key} failed (${res.status}): ${await res.text()}`);
    }
  }

  async get(filePath: string): Promise<Uint8Array | undefined> {
    const key = this.normalizeKey(filePath);
    const res = await this.send("GET", this.objectUrl(key));
    if (res.status === 404) return undefined;
    if (!res.ok) {
      throw new Error(`S3 GET ${key} failed (${res.status}): ${await res.text()}`);
    }
    return new Uint8Array(await res.arrayBuffer());
  }

  async getText(filePath: string): Promise<string | undefined> {
    const bytes = await this.get(filePath);
    return bytes ? UTF8_DEC.decode(bytes) : undefined;
  }

  async exists(filePath: string): Promise<boolean> {
    const key = this.normalizeKey(filePath);
    const res = await this.send("HEAD", this.objectUrl(key));
    if (res.status === 404) return false;
    if (!res.ok) {
      throw new Error(`S3 HEAD ${key} failed (${res.status})`);
    }
    return true;
  }

  async metadata(filePath: string): Promise<ObjectMetadata | undefined> {
    const key = this.normalizeKey(filePath);
    const res = await this.send("HEAD", this.objectUrl(key));
    if (res.status === 404) return undefined;
    if (!res.ok) {
      throw new Error(`S3 HEAD ${key} failed (${res.status})`);
    }
    return {
      size: Number(res.headers.get("content-length") ?? 0),
      contentType: res.headers.get("content-type") ?? undefined,
      etag: res.headers.get("etag") ?? undefined,
      lastModified: res.headers.get("last-modified") ?? undefined,
    };
  }

  async delete(filePath: string): Promise<boolean> {
    const key = this.normalizeKey(filePath);
    const res = await this.send("DELETE", this.objectUrl(key));
    if (res.status === 404) return false;
    if (!res.ok) {
      throw new Error(`S3 DELETE ${key} failed (${res.status}): ${await res.text()}`);
    }
    return true;
  }

  async copy(fromPath: string, toPath: string): Promise<void> {
    const srcKey = this.normalizeKey(fromPath);
    const dstKey = this.normalizeKey(toPath);
    const res = await this.send("PUT", this.objectUrl(dstKey), "", {
      "x-amz-copy-source": `/${encodeURIComponent(this.opts.bucket)}/${srcKey}`,
    });
    if (!res.ok) {
      throw new Error(`S3 COPY ${srcKey} -> ${dstKey} failed (${res.status}): ${await res.text()}`);
    }
  }

  async move(fromPath: string, toPath: string): Promise<void> {
    await this.copy(fromPath, toPath);
    await this.delete(fromPath);
  }

  async files(prefix = ""): Promise<string[]> {
    const fullPrefix = prefix ? this.normalizeKey(prefix) : (this.opts.prefix ?? "");
    const keys: string[] = [];
    let continuationToken: string | undefined;

    do {
      const url = new URL(this.objectUrl());
      url.searchParams.set("list-type", "2");
      if (fullPrefix) url.searchParams.set("prefix", fullPrefix);
      if (continuationToken) url.searchParams.set("continuation-token", continuationToken);

      const res = await this.send("GET", url.toString());
      if (!res.ok) {
        throw new Error(`S3 ListObjectsV2 failed (${res.status}): ${await res.text()}`);
      }
      const xml = await res.text();
      for (const match of xml.matchAll(/<Key>([^<]+)<\/Key>/g)) {
        if (match[1]) keys.push(decodeXmlEntities(match[1]));
      }
      const truncated = /<IsTruncated>true<\/IsTruncated>/.test(xml);
      const nextTokenMatch = xml.match(/<NextContinuationToken>([^<]+)<\/NextContinuationToken>/);
      continuationToken = truncated && nextTokenMatch ? nextTokenMatch[1] : undefined;
    } while (continuationToken);

    return keys;
  }

  async directories(prefix = ""): Promise<string[]> {
    const keys = await this.files(prefix);
    const dirs = new Set<string>();
    const stripPrefix = this.opts.prefix?.replace(/^\/+|\/+$/g, "");
    for (const rawKey of keys) {
      const rel =
        stripPrefix && rawKey.startsWith(`${stripPrefix}/`)
          ? rawKey.slice(stripPrefix.length + 1)
          : rawKey;
      const parts = rel.split("/");
      parts.pop();
      let acc = "";
      for (const part of parts) {
        acc = acc ? `${acc}/${part}` : part;
        dirs.add(acc);
      }
    }
    return [...dirs].sort();
  }

  async size(filePath: string): Promise<number> {
    const meta = await this.metadata(filePath);
    if (!meta) {
      throw new Error(`S3 object not found: "${filePath}"`);
    }
    return meta.size;
  }

  async makeDirectory(_dir: string): Promise<void> {
    // Object stores synthesize virtual directories from key prefixes.
  }

  async deleteDirectory(dir: string): Promise<boolean> {
    const clean = dir.replace(/^\/+|\/+$/g, "");
    const keys = await this.files(clean ? `${clean}/` : "");
    if (keys.length === 0) return false;
    const stripPrefix = this.opts.prefix?.replace(/^\/+|\/+$/g, "");
    for (const rawKey of keys) {
      const rel =
        stripPrefix && rawKey.startsWith(`${stripPrefix}/`)
          ? rawKey.slice(stripPrefix.length + 1)
          : rawKey;
      await this.delete(rel);
    }
    return true;
  }

  temporaryUrl(filePath: string, expiresSeconds = 900): string {
    return presignAwsUrl({
      method: "GET",
      url: this.objectUrl(this.normalizeKey(filePath)),
      service: "s3",
      region: this.opts.region,
      credentials: this.opts.credentials,
      expiresSeconds,
      now: this.now(),
    });
  }

  temporaryUploadUrl(filePath: string, expiresSeconds = 900): string {
    return presignAwsUrl({
      method: "PUT",
      url: this.objectUrl(this.normalizeKey(filePath)),
      service: "s3",
      region: this.opts.region,
      credentials: this.opts.credentials,
      expiresSeconds,
      now: this.now(),
    });
  }
}

function decodeXmlEntities(s: string): string {
  return s
    .replace(/&amp;/g, "&")
    .replace(/&lt;/g, "<")
    .replace(/&gt;/g, ">")
    .replace(/&quot;/g, '"')
    .replace(/&apos;/g, "'");
}
