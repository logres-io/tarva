import { HttpDecodeError, HttpStatusError } from "./errors.js";
import { normalizeHeaders, SseEvent } from "./types.js";

const UTF8_DECODER = new TextDecoder();

/**
 * An outbound HTTP response with Laravel-style status helpers, cookie parsing, JSON decoding,
 * and fluent error-handling helpers (`ensureSuccessful`, `throw`, `throwIf`, `throwUnless`, `onError`).
 */
export class ClientResponse {
  readonly status: number;
  readonly headers: Readonly<Record<string, readonly string[]>>;
  readonly body: Uint8Array;
  readonly url: string;

  private cachedText?: string;

  constructor(
    status: number,
    headers: Headers | Record<string, string | readonly string[]> | readonly [string, string][],
    body: Uint8Array,
    url: string,
  ) {
    this.status = status;
    this.headers = normalizeHeaders(headers);
    this.body = body;
    this.url = url;
  }

  // ---- Status helpers --------------------------------------------------------------------

  successful(): boolean {
    return this.status >= 200 && this.status < 300;
  }

  ok(): boolean {
    return this.status === 200;
  }

  created(): boolean {
    return this.status === 201;
  }

  accepted(): boolean {
    return this.status === 202;
  }

  noContent(): boolean {
    return this.status === 204;
  }

  redirect(): boolean {
    return this.status >= 300 && this.status < 400;
  }

  movedPermanently(): boolean {
    return this.status === 301;
  }

  found(): boolean {
    return this.status === 302;
  }

  failed(): boolean {
    return this.status >= 400;
  }

  clientError(): boolean {
    return this.status >= 400 && this.status < 500;
  }

  serverError(): boolean {
    return this.status >= 500 && this.status < 600;
  }

  badRequest(): boolean {
    return this.status === 400;
  }

  unauthorized(): boolean {
    return this.status === 401;
  }

  paymentRequired(): boolean {
    return this.status === 402;
  }

  forbidden(): boolean {
    return this.status === 403;
  }

  notFound(): boolean {
    return this.status === 404;
  }

  requestTimeout(): boolean {
    return this.status === 408;
  }

  conflict(): boolean {
    return this.status === 409;
  }

  unprocessableEntity(): boolean {
    return this.status === 422;
  }

  tooManyRequests(): boolean {
    return this.status === 429;
  }

  // ---- Headers, cookies & body -----------------------------------------------------------

  header(name: string): string | undefined {
    return this.headers[name.toLowerCase()]?.[0];
  }

  headersList(name: string): readonly string[] {
    return this.headers[name.toLowerCase()] ?? [];
  }

  cookies(): Record<string, string> {
    const out: Record<string, string> = {};
    for (const sc of this.headersList("set-cookie")) {
      const first = sc.split(";")[0] ?? "";
      const eq = first.indexOf("=");
      if (eq > 0) {
        const name = first.slice(0, eq).trim();
        const value = first.slice(eq + 1).trim();
        out[name] = value;
      }
    }
    return out;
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
      throw new HttpDecodeError(`failed to decode JSON response from ${this.url}`, err);
    }
  }

  // ---- Error handling helpers ------------------------------------------------------------

  /** Returns this response if 2xx, otherwise throws `HttpStatusError`. */
  ensureSuccessful(): this {
    if (!this.successful()) {
      throw new HttpStatusError(this);
    }
    return this;
  }

  /** Throws `HttpStatusError` if the response failed (status >= 400). */
  throw(): this {
    if (this.failed()) {
      throw new HttpStatusError(this);
    }
    return this;
  }

  /** Throws `HttpStatusError` if `condition` is truthy (and the response failed, or if condition is a predicate returning true). */
  throwIf(condition: boolean | ((res: ClientResponse) => boolean)): this {
    const shouldThrow =
      typeof condition === "function" ? condition(this) : condition && this.failed();
    if (shouldThrow) {
      throw new HttpStatusError(this);
    }
    return this;
  }

  /** Throws `HttpStatusError` unless `condition` is truthy. */
  throwUnless(condition: boolean | ((res: ClientResponse) => boolean)): this {
    const ok = typeof condition === "function" ? condition(this) : condition;
    if (!ok) {
      throw new HttpStatusError(this);
    }
    return this;
  }

  /** Runs `fn` if the response failed (status >= 400), then returns `this`. */
  onError(fn: (res: ClientResponse) => void): this {
    if (this.failed()) {
      fn(this);
    }
    return this;
  }
}

/**
 * A streaming outbound HTTP response (returned by `PendingRequest.stream(...)`), with built-in
 * WHATWG Server-Sent Events (SSE) parsing via `events()` and `forEachEvent()`.
 */
export class StreamedResponse {
  readonly status: number;
  readonly headers: Readonly<Record<string, readonly string[]>>;
  readonly body: ReadableStream<Uint8Array> | null;
  readonly url: string;

  constructor(
    status: number,
    headers: Headers | Record<string, string | readonly string[]> | readonly [string, string][],
    body: ReadableStream<Uint8Array> | null,
    url: string,
  ) {
    this.status = status;
    this.headers = normalizeHeaders(headers);
    this.body = body;
    this.url = url;
  }

  successful(): boolean {
    return this.status >= 200 && this.status < 300;
  }

  ok(): boolean {
    return this.status === 200;
  }

  failed(): boolean {
    return this.status >= 400;
  }

  header(name: string): string | undefined {
    return this.headers[name.toLowerCase()]?.[0];
  }

  headersList(name: string): readonly string[] {
    return this.headers[name.toLowerCase()] ?? [];
  }

  /**
   * Yields parsed Server-Sent Events per the WHATWG EventSource specification.
   */
  async *events(): AsyncGenerator<SseEvent, void, void> {
    if (!this.body) return;
    const reader = this.body.getReader();
    const decoder = new TextDecoder();
    let buffer = "";
    let eventName: string | undefined;
    let lastId: string | undefined;
    const dataLines: string[] = [];

    const flushEvent = (): SseEvent | undefined => {
      if (dataLines.length === 0) {
        eventName = undefined;
        return undefined;
      }
      const ev = new SseEvent(eventName, dataLines.join("\n"), lastId);
      eventName = undefined;
      dataLines.length = 0;
      return ev;
    };

    const processLine = (line: string): SseEvent | undefined => {
      if (line === "") {
        return flushEvent();
      }
      if (line.startsWith(":")) {
        return undefined;
      }
      const colon = line.indexOf(":");
      const field = colon < 0 ? line : line.slice(0, colon);
      let value = colon < 0 ? "" : line.slice(colon + 1);
      if (value.startsWith(" ")) {
        value = value.slice(1);
      }
      if (field === "event") {
        eventName = value;
      } else if (field === "id") {
        if (!value.includes("\0")) lastId = value;
      } else if (field === "data") {
        dataLines.push(value);
      }
      return undefined;
    };

    try {
      while (true) {
        const { done, value } = await reader.read();
        if (value) {
          buffer += decoder.decode(value, { stream: true });
        }
        if (done) {
          buffer += decoder.decode();
        }

        // Split on \r\n, \n, or \r (preserving trailing partial line until done)
        let idx = 0;
        while (idx < buffer.length) {
          const nl = buffer.indexOf("\n", idx);
          const cr = buffer.indexOf("\r", idx);
          let end = -1;
          let step = 1;
          if (cr >= 0 && (nl < 0 || cr < nl)) {
            if (cr + 1 < buffer.length && buffer.charCodeAt(cr + 1) === 10) {
              end = cr;
              step = 2;
            } else if (cr + 1 === buffer.length && !done) {
              // Wait for next chunk in case \r is followed by \n
              break;
            } else {
              end = cr;
              step = 1;
            }
          } else if (nl >= 0) {
            end = nl;
            step = 1;
          } else {
            break;
          }
          const line = buffer.slice(idx, end);
          idx = end + step;
          const ev = processLine(line);
          if (ev) yield ev;
        }
        buffer = buffer.slice(idx);

        if (done) {
          if (buffer.length > 0) {
            const ev = processLine(buffer);
            if (ev) yield ev;
            buffer = "";
          }
          const finalEv = flushEvent();
          if (finalEv) yield finalEv;
          break;
        }
      }
    } finally {
      reader.releaseLock();
    }
  }

  async forEachEvent(fn: (event: SseEvent) => void | Promise<void>): Promise<void> {
    for await (const ev of this.events()) {
      await fn(ev);
    }
  }

  async readAllEvents(): Promise<SseEvent[]> {
    const out: SseEvent[] = [];
    for await (const ev of this.events()) {
      out.push(ev);
    }
    return out;
  }

  async bytes(): Promise<Uint8Array> {
    if (!this.body) return new Uint8Array(0);
    const reader = this.body.getReader();
    const chunks: Uint8Array[] = [];
    let total = 0;
    try {
      while (true) {
        const { done, value } = await reader.read();
        if (done) break;
        if (value) {
          chunks.push(value);
          total += value.byteLength;
        }
      }
    } finally {
      reader.releaseLock();
    }
    const out = new Uint8Array(total);
    let offset = 0;
    for (const chunk of chunks) {
      out.set(chunk, offset);
      offset += chunk.byteLength;
    }
    return out;
  }

  async text(): Promise<string> {
    return UTF8_DECODER.decode(await this.bytes());
  }

  async close(): Promise<void> {
    if (this.body && !this.body.locked) {
      await this.body.cancel();
    }
  }
}
