import { open } from "node:fs/promises";
import { Cookie, parseRequestCookies } from "./cookies.js";
import {
  isMultipartContentType,
  parseMultipartFormData,
  type ParsedMultipartData,
  type UploadedFile,
} from "./uploaded-file.js";

export type HttpMethod = "GET" | "HEAD" | "POST" | "PUT" | "PATCH" | "DELETE" | "OPTIONS";

export interface HeaderPair {
  readonly name: string;
  readonly value: string;
}

export class HttpException extends Error {
  readonly isTarvaHttpException = true;
  readonly status: number;
  readonly headers: readonly HeaderPair[];

  constructor(status: number, message: string, headers: readonly HeaderPair[] = []) {
    super(message);
    this.name = "HttpException";
    if (status < 400 || status > 599) {
      throw new Error(`HTTP error status must be 400-599, got ${status}`);
    }
    this.status = status;
    this.headers = [...headers];
  }

  static badRequest(message = "Bad Request"): HttpException {
    return new HttpException(400, message);
  }

  static unauthorized(message = "Unauthenticated."): HttpException {
    return new HttpException(401, message);
  }

  static forbidden(message = "This action is unauthorized."): HttpException {
    return new HttpException(403, message);
  }

  static notFound(message = "Not Found"): HttpException {
    return new HttpException(404, message);
  }

  static conflict(message = "Conflict"): HttpException {
    return new HttpException(409, message);
  }

  static preconditionFailed(message = "Precondition Failed"): HttpException {
    return new HttpException(412, message);
  }

  static payloadTooLarge(message = "Payload Too Large"): HttpException {
    return new HttpException(413, message);
  }

  static unprocessable(message = "Unprocessable Entity"): HttpException {
    return new HttpException(422, message);
  }

  static tooManyRequests(retryAfterSeconds: number, message = "Too Many Attempts."): HttpException {
    return new HttpException(429, message, [
      { name: "Retry-After", value: String(retryAfterSeconds) },
    ]);
  }

  static abortIf(condition: boolean, status: number, message: string): void {
    if (condition) throw new HttpException(status, message);
  }

  static abortUnless(condition: boolean, status: number, message: string): void {
    if (!condition) throw new HttpException(status, message);
  }

  withHeader(name: string, value: string): HttpException {
    return new HttpException(this.status, this.message, [...this.headers, { name, value }]);
  }
}

export class ValidationException extends HttpException {
  readonly isTarvaValidationException = true;
  readonly errors: Readonly<Record<string, readonly string[]>>;
  readonly errorBag: string;

  constructor(
    errors: Record<string, string | readonly string[]>,
    message?: string,
    errorBag = "default",
  ) {
    const normalized: Record<string, readonly string[]> = {};
    let firstMessage = "The given data was invalid.";
    let setFirst = false;
    for (const [k, v] of Object.entries(errors)) {
      const list = Array.isArray(v) ? [...v] : [v];
      normalized[k] = list;
      if (!setFirst && list[0]) {
        firstMessage = list[0];
        setFirst = true;
      }
    }
    super(422, message ?? firstMessage);
    this.name = "ValidationException";
    this.errors = normalized;
    this.errorBag = errorBag;
  }
}

export interface RequestInitData {
  method: HttpMethod;
  target: string;
  headers?: Record<string, string | readonly string[]>;
  body?: Uint8Array;
  remoteAddress?: string;
  params?: Record<string, string>;
  routeName?: string;
}

const EMPTY_BYTES = new Uint8Array(0);
const UTF8_DECODER = new TextDecoder();
const UTF8_ENCODER = new TextEncoder();

export class TarvaRequest {
  readonly method: HttpMethod;
  readonly path: string;
  readonly rawQuery: string | undefined;
  readonly body: Uint8Array;
  readonly remoteAddress: string | undefined;
  readonly params: Readonly<Record<string, string>>;
  readonly routeName: string | undefined;

  private readonly headerMap: Map<string, string[]>;
  private parsedQuery?: Map<string, string[]>;
  private parsedCookies?: Record<string, string>;
  private parsedMultipart?: ParsedMultipartData;

  constructor(init: RequestInitData) {
    this.method = init.method;
    const qIdx = init.target.indexOf("?");
    const rawPath = qIdx >= 0 ? init.target.slice(0, qIdx) : init.target;
    this.path = rawPath === "" ? "/" : rawPath;
    this.rawQuery = qIdx >= 0 ? init.target.slice(qIdx + 1) : undefined;
    this.body = init.body ?? EMPTY_BYTES;
    this.remoteAddress = init.remoteAddress;
    this.params = Object.freeze({ ...(init.params ?? {}) });
    this.routeName = init.routeName;
    this.headerMap = new Map();
    if (init.headers) {
      for (const [k, v] of Object.entries(init.headers)) {
        const lower = k.toLowerCase();
        const list = Array.isArray(v) ? [...v] : [v];
        const existing = this.headerMap.get(lower);
        if (existing) existing.push(...list);
        else this.headerMap.set(lower, list);
      }
    }
  }

  static of(method: HttpMethod, target: string, init: Partial<RequestInitData> = {}): TarvaRequest {
    return new TarvaRequest({ method, target, ...init });
  }

  withRoute(routeName: string | undefined, params: Record<string, string>): TarvaRequest {
    const headers: Record<string, string[]> = {};
    for (const [k, v] of this.headerMap) headers[k] = [...v];
    return new TarvaRequest({
      method: this.method,
      target: this.rawQuery !== undefined ? `${this.path}?${this.rawQuery}` : this.path,
      headers,
      body: this.body,
      remoteAddress: this.remoteAddress,
      params,
      routeName,
    });
  }

  withCookies(cookies: Readonly<Record<string, string>>): TarvaRequest {
    const headers: Record<string, string[]> = {};
    for (const [k, v] of this.headerMap) {
      if (k !== "cookie") headers[k] = [...v];
    }
    const entries = Object.entries(cookies);
    if (entries.length > 0) {
      headers["cookie"] = [entries.map(([k, v]) => `${k}=${v}`).join("; ")];
    }
    const next = new TarvaRequest({
      method: this.method,
      target: this.rawQuery !== undefined ? `${this.path}?${this.rawQuery}` : this.path,
      headers,
      body: this.body,
      remoteAddress: this.remoteAddress,
      params: { ...this.params },
      routeName: this.routeName,
    });
    next.parsedCookies = { ...cookies };
    return next;
  }

  header(name: string): string | undefined {
    return this.headerMap.get(name.toLowerCase())?.[0];
  }

  headersAll(name: string): readonly string[] {
    return this.headerMap.get(name.toLowerCase()) ?? [];
  }

  headersEntries(): [string, readonly string[]][] {
    return [...this.headerMap.entries()];
  }

  param(name: string): string {
    const v = this.params[name];
    if (v === undefined) {
      throw new Error(`route has no parameter '{${name}}'`);
    }
    return v;
  }

  paramInt(name: string): number {
    const raw = this.param(name);
    if (!/^-?\d+$/.test(raw)) throw HttpException.notFound();
    return Number.parseInt(raw, 10);
  }

  query(name: string): string | undefined {
    return this.queryMap().get(name)?.[0];
  }

  queryAll(name: string): readonly string[] {
    return this.queryMap().get(name) ?? [];
  }

  queryMap(): ReadonlyMap<string, readonly string[]> {
    if (!this.parsedQuery) {
      this.parsedQuery = new Map();
      if (this.rawQuery) {
        const sp = new URLSearchParams(this.rawQuery);
        for (const [k, v] of sp.entries()) {
          const list = this.parsedQuery.get(k);
          if (list) list.push(v);
          else this.parsedQuery.set(k, [v]);
        }
      }
    }
    return this.parsedQuery;
  }

  cookies(): Readonly<Record<string, string>> {
    if (!this.parsedCookies) {
      this.parsedCookies = parseRequestCookies(this.header("cookie"));
    }
    return this.parsedCookies;
  }

  cookie(name: string): string | undefined {
    return this.cookies()[name];
  }

  bearerToken(): string | undefined {
    const auth = this.header("authorization");
    if (!auth || auth.length <= 7 || !auth.slice(0, 7).toLowerCase().startsWith("bearer ")) {
      return undefined;
    }
    const token = auth.slice(7).trim();
    return token || undefined;
  }

  text(): string {
    return UTF8_DECODER.decode(this.body);
  }

  json<T = unknown>(): T {
    if (this.body.byteLength === 0) {
      throw HttpException.badRequest("A JSON body is required.");
    }
    try {
      return JSON.parse(this.text()) as T;
    } catch {
      throw HttpException.badRequest("The JSON body is malformed.");
    }
  }

  form(): Record<string, string> {
    if (this.isMultipart()) {
      const out: Record<string, string> = {};
      for (const [k, vals] of Object.entries(this.multipart().fields)) {
        if (vals.length > 0) out[k] = vals[0]!;
      }
      return out;
    }
    const out: Record<string, string> = {};
    const sp = new URLSearchParams(this.text());
    for (const [k, v] of sp.entries()) {
      if (!(k in out)) out[k] = v;
    }
    return out;
  }

  isMultipart(): boolean {
    return isMultipartContentType(this.header("content-type"));
  }

  multipartFields(): Readonly<Record<string, readonly string[]>> {
    return this.multipart().fields;
  }

  files(): Readonly<Record<string, readonly UploadedFile[]>>;
  files(name: string): readonly UploadedFile[];
  files(name?: string): Readonly<Record<string, readonly UploadedFile[]>> | readonly UploadedFile[] {
    const map = this.multipart().files;
    if (name === undefined) return map;
    return map[name] ?? [];
  }

  file(name: string): UploadedFile | undefined {
    const list = this.multipart().files[name];
    return list && list.length > 0 ? list[0] : undefined;
  }

  hasFile(name: string): boolean {
    return this.file(name) !== undefined;
  }

  allFiles(): Readonly<Record<string, readonly UploadedFile[]>> {
    return this.multipart().files;
  }

  private multipart(): ParsedMultipartData {
    if (!this.parsedMultipart) {
      this.parsedMultipart = parseMultipartFormData(this.header("content-type"), this.body);
    }
    return this.parsedMultipart;
  }

  isJson(): boolean {
    const ct = this.header("content-type")?.toLowerCase() ?? "";
    return ct.includes("/json") || ct.includes("+json");
  }

  wantsJson(): boolean {
    const accept = this.header("accept")?.toLowerCase() ?? "";
    if (accept.includes("/json") || accept.includes("+json")) return true;
    const xhr = this.header("x-requested-with")?.toLowerCase() === "xmlhttprequest";
    if (xhr && (accept === "" || accept.includes("*/*"))) return true;
    return this.path === "/api" || this.path.startsWith("/api/");
  }
}

export interface StreamWriter {
  write(chunk: string | Uint8Array): void | Promise<void>;
  close(): void;
}

export type StreamCallback = (writer: StreamWriter) => void | Promise<void>;

/** Part of a file on disk. The server sends it at the client's pace, without reading it into memory. */
export interface FileResponseBody {
  readonly kind: "file";
  readonly path: string;
  /** First byte to send. */
  readonly offset: number;
  /** Number of bytes to send. */
  readonly size: number;
}

export type ResponseBody =
  | { readonly kind: "empty" }
  | FileResponseBody
  | { readonly kind: "bytes"; readonly bytes: Uint8Array }
  | { readonly kind: "stream"; readonly callback: StreamCallback };

async function readFilePart(body: FileResponseBody): Promise<Uint8Array> {
  const file = await open(body.path);
  try {
    const out = new Uint8Array(body.size);
    let filled = 0;
    while (filled < body.size) {
      const { bytesRead } = await file.read(out, filled, body.size - filled, body.offset + filled);
      if (bytesRead === 0) throw new Error(`${body.path} is shorter than expected`);
      filled += bytesRead;
    }
    return out;
  } finally {
    await file.close();
  }
}

export class TarvaResponse {
  readonly status: number;
  readonly headers: readonly HeaderPair[];
  readonly body: ResponseBody;

  constructor(status: number, headers: readonly HeaderPair[], body: ResponseBody) {
    this.status = status;
    this.headers = headers;
    this.body = body;
  }

  static text(body: string, status = 200): TarvaResponse {
    return new TarvaResponse(
      status,
      [{ name: "Content-Type", value: "text/plain; charset=utf-8" }],
      { kind: "bytes", bytes: UTF8_ENCODER.encode(body) },
    );
  }

  static html(body: string, status = 200): TarvaResponse {
    return new TarvaResponse(
      status,
      [{ name: "Content-Type", value: "text/html; charset=utf-8" }],
      { kind: "bytes", bytes: UTF8_ENCODER.encode(body) },
    );
  }

  static json(payload: unknown, status = 200): TarvaResponse {
    return new TarvaResponse(
      status,
      [{ name: "Content-Type", value: "application/json; charset=utf-8" }],
      { kind: "bytes", bytes: UTF8_ENCODER.encode(JSON.stringify(payload)) },
    );
  }

  static bytes(status: number, bytes: Uint8Array, contentType: string): TarvaResponse {
    return new TarvaResponse(
      status,
      [{ name: "Content-Type", value: contentType }],
      { kind: "bytes", bytes },
    );
  }

  static status(status: number): TarvaResponse {
    return new TarvaResponse(status, [], { kind: "empty" });
  }

  static noContent(): TarvaResponse {
    return TarvaResponse.status(204);
  }

  static redirect(location: string, status = 302): TarvaResponse {
    return new TarvaResponse(status, [{ name: "Location", value: location }], { kind: "empty" });
  }

  static stream(contentType: string, callback: StreamCallback, status = 200): TarvaResponse {
    return new TarvaResponse(
      status,
      [{ name: "Content-Type", value: contentType }],
      { kind: "stream", callback },
    );
  }

  withStatus(status: number): TarvaResponse {
    return new TarvaResponse(status, this.headers, this.body);
  }

  withHeader(name: string, value: string): TarvaResponse {
    const lower = name.toLowerCase();
    const filtered = this.headers.filter((h) => h.name.toLowerCase() !== lower);
    filtered.push({ name, value });
    return new TarvaResponse(this.status, filtered, this.body);
  }

  withAddedHeader(name: string, value: string): TarvaResponse {
    return new TarvaResponse(this.status, [...this.headers, { name, value }], this.body);
  }

  withCookie(cookie: Cookie): TarvaResponse {
    return this.withAddedHeader("Set-Cookie", cookie.toSetCookieHeader());
  }

  withoutBody(): TarvaResponse {
    return new TarvaResponse(this.status, this.headers, { kind: "empty" });
  }

  header(name: string): string | undefined {
    const lower = name.toLowerCase();
    return this.headers.find((h) => h.name.toLowerCase() === lower)?.value;
  }

  headersAll(name: string): string[] {
    const lower = name.toLowerCase();
    return this.headers.filter((h) => h.name.toLowerCase() === lower).map((h) => h.value);
  }

  async bodyBytes(): Promise<Uint8Array> {
    if (this.body.kind === "empty") return EMPTY_BYTES;
    if (this.body.kind === "bytes") return this.body.bytes;
    if (this.body.kind === "file") return readFilePart(this.body);
    const chunks: Uint8Array[] = [];
    let total = 0;
    const writer: StreamWriter = {
      write(chunk) {
        const b = typeof chunk === "string" ? UTF8_ENCODER.encode(chunk) : chunk;
        chunks.push(b);
        total += b.byteLength;
      },
      close() {},
    };
    await this.body.callback(writer);
    const out = new Uint8Array(total);
    let offset = 0;
    for (const c of chunks) {
      out.set(c, offset);
      offset += c.byteLength;
    }
    return out;
  }

  async bodyText(): Promise<string> {
    return UTF8_DECODER.decode(await this.bodyBytes());
  }
}

export type Handler = (request: TarvaRequest) => TarvaResponse | Promise<TarvaResponse>;

export type MiddlewareTerminate = (
  request: TarvaRequest,
  response: TarvaResponse,
) => void | Promise<void>;

export type MiddlewareFn = (
  request: TarvaRequest,
  next: Handler,
) => TarvaResponse | Promise<TarvaResponse>;

export type Middleware = MiddlewareFn & {
  terminate?: MiddlewareTerminate;
};

export type TerminableMiddleware = MiddlewareFn & {
  terminate: MiddlewareTerminate;
};

export type MiddlewareRef = string | Middleware;

/**
 * Wraps a middleware handler with a Laravel-style `terminate(request, response)` hook that runs
 * after the response is produced (without mutating the original `handle` function).
 */
export function terminableMiddleware(
  handle: MiddlewareFn,
  terminate: MiddlewareTerminate,
): TerminableMiddleware {
  const wrapped: TerminableMiddleware = (request, next) => handle(request, next);
  wrapped.terminate = terminate;
  return wrapped;
}

export function isTerminableMiddleware(mw: Middleware): mw is TerminableMiddleware {
  return typeof mw.terminate === "function";
}
