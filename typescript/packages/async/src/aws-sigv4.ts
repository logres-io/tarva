import { createHash, createHmac } from "node:crypto";

export interface AwsCredentials {
  readonly accessKeyId: string;
  readonly secretAccessKey: string;
  readonly sessionToken?: string;
}

export interface SignAwsRequestOptions {
  readonly method: string;
  readonly url: string;
  readonly service: string;
  readonly region: string;
  readonly credentials: AwsCredentials;
  readonly headers?: Record<string, string>;
  readonly body?: Uint8Array | string;
  /** SHA-256 of the body in hex, for a body that is not in memory. Replaces `body`. */
  readonly payloadHash?: string;
  readonly now?: Date;
}

function sha256Hex(data: Uint8Array | string): string {
  return createHash("sha256").update(data).digest("hex");
}

function hmac(key: Uint8Array | string, data: string): Buffer {
  return createHmac("sha256", key).update(data, "utf8").digest();
}

function formatAmzDate(date: Date): { amzDate: string; dateStamp: string } {
  const iso = date.toISOString().replace(/[:-]|\.\d{3}/g, "");
  return { amzDate: iso, dateStamp: iso.slice(0, 8) };
}

function encodeRfc3986(str: string): string {
  return encodeURIComponent(str).replace(
    /[!'()*]/g,
    (ch) => `%${ch.charCodeAt(0).toString(16).toUpperCase()}`,
  );
}

function canonicalUri(pathname: string): string {
  return pathname
    .split("/")
    .map((seg) => encodeRfc3986(decodeURIComponent(seg)))
    .join("/");
}

function canonicalQuery(searchParams: URLSearchParams): string {
  const pairs: Array<[string, string]> = [];
  searchParams.forEach((v, k) => {
    pairs.push([encodeRfc3986(k), encodeRfc3986(v)]);
  });
  pairs.sort((a, b) => (a[0] === b[0] ? a[1].localeCompare(b[1]) : a[0].localeCompare(b[0])));
  return pairs.map(([k, v]) => `${k}=${v}`).join("&");
}

function deriveSigningKey(
  secretAccessKey: string,
  dateStamp: string,
  region: string,
  service: string,
): Buffer {
  const kDate = hmac(`AWS4${secretAccessKey}`, dateStamp);
  const kRegion = hmac(kDate, region);
  const kService = hmac(kRegion, service);
  return hmac(kService, "aws4_request");
}

/**
 * Pure-TypeScript AWS Signature Version 4 request signer (zero external dependencies).
 * Powers S3/R2/MinIO storage, Amazon SES v2 mail, and Amazon SQS queues.
 */
export function signAwsRequest(opts: SignAwsRequestOptions): Record<string, string> {
  const parsed = new URL(opts.url);
  const { amzDate, dateStamp } = formatAmzDate(opts.now ?? new Date());
  const payloadHash = opts.payloadHash ?? sha256Hex(opts.body ?? "");

  const headers: Record<string, string> = {};
  for (const [k, v] of Object.entries(opts.headers ?? {})) {
    headers[k.toLowerCase()] = v.trim();
  }
  headers["host"] = parsed.host;
  headers["x-amz-date"] = amzDate;
  headers["x-amz-content-sha256"] = payloadHash;
  if (opts.credentials.sessionToken) {
    headers["x-amz-security-token"] = opts.credentials.sessionToken;
  }

  const sortedNames = Object.keys(headers).sort();
  const canonicalHeaders = sortedNames.map((k) => `${k}:${headers[k]}\n`).join("");
  const signedHeaders = sortedNames.join(";");

  const canonicalRequest = [
    opts.method.toUpperCase(),
    canonicalUri(parsed.pathname || "/"),
    canonicalQuery(parsed.searchParams),
    canonicalHeaders,
    signedHeaders,
    payloadHash,
  ].join("\n");

  const credentialScope = `${dateStamp}/${opts.region}/${opts.service}/aws4_request`;
  const stringToSign = [
    "AWS4-HMAC-SHA256",
    amzDate,
    credentialScope,
    sha256Hex(canonicalRequest),
  ].join("\n");

  const signingKey = deriveSigningKey(
    opts.credentials.secretAccessKey,
    dateStamp,
    opts.region,
    opts.service,
  );
  const signature = hmac(signingKey, stringToSign).toString("hex");

  headers["authorization"] =
    `AWS4-HMAC-SHA256 Credential=${opts.credentials.accessKeyId}/${credentialScope}, ` +
    `SignedHeaders=${signedHeaders}, Signature=${signature}`;

  return headers;
}

export interface PresignAwsUrlOptions {
  readonly method: "GET" | "PUT";
  readonly url: string;
  readonly service: string;
  readonly region: string;
  readonly credentials: AwsCredentials;
  readonly expiresSeconds: number;
  readonly now?: Date;
}

/** Generates a SigV4 query-string presigned URL (for S3/R2 temporary download/upload links). */
export function presignAwsUrl(opts: PresignAwsUrlOptions): string {
  const parsed = new URL(opts.url);
  const { amzDate, dateStamp } = formatAmzDate(opts.now ?? new Date());
  const credentialScope = `${dateStamp}/${opts.region}/${opts.service}/aws4_request`;

  parsed.searchParams.set("X-Amz-Algorithm", "AWS4-HMAC-SHA256");
  parsed.searchParams.set("X-Amz-Credential", `${opts.credentials.accessKeyId}/${credentialScope}`);
  parsed.searchParams.set("X-Amz-Date", amzDate);
  parsed.searchParams.set("X-Amz-Expires", String(Math.max(1, Math.min(604_800, Math.floor(opts.expiresSeconds)))));
  parsed.searchParams.set("X-Amz-SignedHeaders", "host");
  if (opts.credentials.sessionToken) {
    parsed.searchParams.set("X-Amz-Security-Token", opts.credentials.sessionToken);
  }

  const canonicalRequest = [
    opts.method,
    canonicalUri(parsed.pathname || "/"),
    canonicalQuery(parsed.searchParams),
    `host:${parsed.host}\n`,
    "host",
    "UNSIGNED-PAYLOAD",
  ].join("\n");

  const stringToSign = [
    "AWS4-HMAC-SHA256",
    amzDate,
    credentialScope,
    sha256Hex(canonicalRequest),
  ].join("\n");

  const signingKey = deriveSigningKey(
    opts.credentials.secretAccessKey,
    dateStamp,
    opts.region,
    opts.service,
  );
  const signature = hmac(signingKey, stringToSign).toString("hex");
  parsed.searchParams.set("X-Amz-Signature", signature);
  return parsed.toString();
}
