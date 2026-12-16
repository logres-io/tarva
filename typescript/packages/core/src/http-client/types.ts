import { basename } from "node:path";
import type { HttpMethod } from "../http/types.js";
import { HttpDecodeError } from "./errors.js";
import type { ClientResponse } from "./response.js";

const UTF8_ENCODER = new TextEncoder();
const UTF8_DECODER = new TextDecoder();

export type QueryParamPrimitive = string | number | boolean;
export type QueryParamValue = QueryParamPrimitive | readonly QueryParamPrimitive[];
export type QueryParams = Readonly<Record<string, QueryParamValue>>;

/**
 * Represents a file or binary part attached to a multipart request (`PendingRequest.attach`).
 */
export class Attachment {
  readonly bytes: Uint8Array | undefined;
  readonly filePath: string | undefined;
  readonly filename: string;
  readonly contentType: string | undefined;

  private constructor(init: {
    bytes?: Uint8Array;
    filePath?: string;
    filename: string;
    contentType?: string;
  }) {
    this.bytes = init.bytes;
    this.filePath = init.filePath;
    this.filename = init.filename;
    this.contentType = init.contentType;
  }

  static of(content: Uint8Array | string, filename: string, contentType?: string): Attachment {
    const bytes = typeof content === "string" ? UTF8_ENCODER.encode(content) : content;
    return new Attachment({ bytes, filename, contentType });
  }

  static file(path: string, filename?: string, contentType?: string): Attachment {
    return new Attachment({
      filePath: path,
      filename: filename ?? basename(path),
      contentType,
    });
  }
}

export interface MultipartFile {
  readonly field: string;
  readonly filename: string;
  readonly contentType: string;
  readonly bytes: Uint8Array;
}

/**
 * Mutable view of an outbound request passed to `beforeSending` hooks right before dispatch.
 */
export class OutgoingRequest {
  readonly method: HttpMethod;
  readonly url: string;
  readonly headers: Record<string, string>;
  readonly body: Uint8Array;

  constructor(method: HttpMethod, url: string, headers: Record<string, string>, body: Uint8Array) {
    this.method = method;
    this.url = url;
    this.headers = headers;
    this.body = body;
  }

  header(name: string): string | undefined {
    const lower = name.toLowerCase();
    for (const [k, v] of Object.entries(this.headers)) {
      if (k.toLowerCase() === lower) return v;
    }
    return undefined;
  }

  setHeader(name: string, value: string): this {
    const lower = name.toLowerCase();
    for (const k of Object.keys(this.headers)) {
      if (k.toLowerCase() === lower) delete this.headers[k];
    }
    this.headers[name] = value;
    return this;
  }
}

/**
 * Immutable snapshot of an outbound request captured by `HttpFake` for test assertions.
 */
export class RecordedRequest {
  readonly method: HttpMethod;
  readonly url: string;
  readonly headers: Readonly<Record<string, readonly string[]>>;
  readonly body: Uint8Array;
  readonly files: readonly MultipartFile[];

  private cachedText?: string;

  constructor(
    method: HttpMethod,
    url: string,
    headers: Record<string, string | readonly string[]>,
    body: Uint8Array,
    files: readonly MultipartFile[] = [],
  ) {
    this.method = method;
    this.url = url;
    const normalized: Record<string, readonly string[]> = {};
    for (const [k, v] of Object.entries(headers)) {
      const lower = k.toLowerCase();
      const list = Array.isArray(v) ? [...v] : [v];
      const existing = normalized[lower];
      normalized[lower] = existing ? [...existing, ...list] : list;
    }
    this.headers = Object.freeze(normalized);
    this.body = body;
    this.files = Object.freeze([...files]);
  }

  header(name: string): string | undefined {
    return this.headers[name.toLowerCase()]?.[0];
  }

  headersList(name: string): readonly string[] {
    return this.headers[name.toLowerCase()] ?? [];
  }

  hasHeader(name: string, value?: string): boolean {
    const values = this.headers[name.toLowerCase()];
    if (!values || values.length === 0) return false;
    if (value === undefined) return true;
    return values.includes(value);
  }

  text(): string {
    if (this.cachedText === undefined) {
      this.cachedText = UTF8_DECODER.decode(this.body);
    }
    return this.cachedText;
  }

  json<T = unknown>(): T {
    try {
      return JSON.parse(this.text()) as T;
    } catch (err) {
      throw new HttpDecodeError(`failed to decode JSON request body for ${this.method} ${this.url}`, err);
    }
  }

  isJson(): boolean {
    const ct = this.header("content-type")?.toLowerCase() ?? "";
    return ct.includes("/json") || ct.includes("+json");
  }

  isForm(): boolean {
    const ct = this.header("content-type")?.toLowerCase() ?? "";
    return ct.includes("application/x-www-form-urlencoded");
  }

  isMultipart(): boolean {
    const ct = this.header("content-type")?.toLowerCase() ?? "";
    return ct.includes("multipart/form-data");
  }
}

export interface RecordedExchange {
  readonly request: RecordedRequest;
  readonly response: ClientResponse | undefined;
}

/**
 * A single Server-Sent Event parsed from an `event-stream` response body.
 */
export class SseEvent {
  readonly event: string | undefined;
  readonly data: string;
  readonly id: string | undefined;

  constructor(event: string | undefined, data: string, id: string | undefined) {
    this.event = event;
    this.data = data;
    this.id = id;
  }

  json<T = unknown>(): T {
    try {
      return JSON.parse(this.data) as T;
    } catch (err) {
      throw new HttpDecodeError("failed to decode SSE event JSON", err);
    }
  }
}

export function normalizeHeaders(
  input: Headers | Record<string, string | readonly string[]> | readonly [string, string][],
): Readonly<Record<string, readonly string[]>> {
  const map = new Map<string, string[]>();
  const add = (k: string, v: string) => {
    const lower = k.toLowerCase();
    const list = map.get(lower);
    if (list) list.push(v);
    else map.set(lower, [v]);
  };

  if (input instanceof Headers) {
    // Handle multi-value Set-Cookie cleanly across both Node (Undici) and Bun.
    const maybeGetSetCookie = (input as Headers & { getSetCookie?: () => string[] }).getSetCookie;
    const setCookies = typeof maybeGetSetCookie === "function" ? maybeGetSetCookie.call(input) : [];
    input.forEach((value, key) => {
      if (key.toLowerCase() === "set-cookie" && setCookies.length > 0) return;
      add(key, value);
    });
    for (const sc of setCookies) {
      add("set-cookie", sc);
    }
  } else if (Array.isArray(input)) {
    for (const [k, v] of input) {
      add(k, v);
    }
  } else {
    for (const [k, v] of Object.entries(input)) {
      if (typeof v === "string") {
        add(k, v);
      } else {
        for (const item of v) add(k, item);
      }
    }
  }

  const out: Record<string, readonly string[]> = {};
  for (const [k, v] of map) {
    out[k] = Object.freeze(v);
  }
  return Object.freeze(out);
}
