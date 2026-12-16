import type { Application } from "../application.js";
import { HttpConnectionError, StrayRequestError } from "./errors.js";
import { ClientResponse } from "./response.js";
import { HTTP_CLIENT_KEY } from "./service.js";
import type { RecordedExchange, RecordedRequest } from "./types.js";
import { matchesUrl } from "./url-matcher.js";

const UTF8_ENCODER = new TextEncoder();

export class FakeResponse {
  readonly kind = "response" as const;
  private statusCode: number;
  private readonly headerEntries: Array<[string, string]>;
  private bodyBytes: Uint8Array;

  constructor(
    status = 200,
    body: Uint8Array | string = new Uint8Array(0),
    headers: Record<string, string | readonly string[]> = {},
  ) {
    this.statusCode = status;
    this.bodyBytes = typeof body === "string" ? UTF8_ENCODER.encode(body) : body;
    this.headerEntries = [];
    for (const [k, v] of Object.entries(headers)) {
      if (typeof v === "string") {
        this.headerEntries.push([k, v]);
      } else {
        for (const item of v) this.headerEntries.push([k, item]);
      }
    }
  }

  static status(status: number, headers: Record<string, string | readonly string[]> = {}): FakeResponse {
    return new FakeResponse(status, new Uint8Array(0), headers);
  }

  static text(
    body: string,
    status = 200,
    headers: Record<string, string | readonly string[]> = {},
  ): FakeResponse {
    const hdrs: Record<string, string | readonly string[]> = {
      "Content-Type": "text/plain; charset=utf-8",
      ...headers,
    };
    return new FakeResponse(status, body, hdrs);
  }

  static json(
    value: unknown,
    status = 200,
    headers: Record<string, string | readonly string[]> = {},
  ): FakeResponse {
    const hdrs: Record<string, string | readonly string[]> = {
      "Content-Type": "application/json; charset=utf-8",
      ...headers,
    };
    return new FakeResponse(status, JSON.stringify(value), hdrs);
  }

  withStatus(status: number): FakeResponse {
    const next = this.clone();
    next.statusCode = status;
    return next;
  }

  withHeader(name: string, value: string): FakeResponse {
    const next = this.clone();
    const lower = name.toLowerCase();
    // Allow multiple Set-Cookie headers; replace single-value headers.
    if (lower !== "set-cookie") {
      for (let i = next.headerEntries.length - 1; i >= 0; i--) {
        if (next.headerEntries[i]![0].toLowerCase() === lower) {
          next.headerEntries.splice(i, 1);
        }
      }
    }
    next.headerEntries.push([name, value]);
    return next;
  }

  withAddedHeader(name: string, value: string): FakeResponse {
    const next = this.clone();
    next.headerEntries.push([name, value]);
    return next;
  }

  withHeaders(headers: Record<string, string>): FakeResponse {
    let cur: FakeResponse = this;
    for (const [k, v] of Object.entries(headers)) {
      cur = cur.withHeader(k, v);
    }
    return cur;
  }

  withBody(body: Uint8Array | string, contentType?: string): FakeResponse {
    const next = this.clone();
    next.bodyBytes = typeof body === "string" ? UTF8_ENCODER.encode(body) : body;
    return contentType ? next.withHeader("Content-Type", contentType) : next;
  }

  toClientResponse(url: string): ClientResponse {
    return new ClientResponse(this.statusCode, this.headerEntries, this.bodyBytes, url);
  }

  private clone(): FakeResponse {
    const copy = new FakeResponse(this.statusCode, this.bodyBytes);
    for (const entry of this.headerEntries) {
      copy.headerEntries.push([entry[0], entry[1]]);
    }
    return copy;
  }
}

export class FakeConnectionFailure {
  readonly kind = "connection_failure" as const;

  constructor(
    readonly message: string,
    readonly isTimeout: boolean,
  ) {}
}

export class FakeSequence {
  readonly kind = "sequence" as const;
  private readonly items: FakeAnswer[];
  private cursor = 0;
  private fallback: FakeAnswer | undefined;

  constructor(answers: readonly FakeAnswer[] = []) {
    this.items = [...answers];
  }

  push(answer: FakeAnswer): this {
    this.items.push(answer);
    return this;
  }

  pushStatus(status: number, headers: Record<string, string> = {}): this {
    this.items.push(FakeResponse.status(status, headers));
    return this;
  }

  whenEmpty(answer: FakeAnswer): this {
    this.fallback = answer;
    return this;
  }

  next(method: string, url: string): FakeAnswer {
    if (this.cursor < this.items.length) {
      return this.items[this.cursor++]!;
    }
    if (this.fallback !== undefined) {
      return this.fallback;
    }
    throw new Error(`HttpFake sequence exhausted for ${method} ${url}`);
  }
}

export class FakeCallback {
  readonly kind = "callback" as const;

  constructor(readonly handler: (request: RecordedRequest) => FakeAnswer | Promise<FakeAnswer>) {}
}

export type FakeAnswer = FakeResponse | FakeConnectionFailure | FakeSequence | FakeCallback;

interface FakeRule {
  readonly pattern: string;
  readonly answer: FakeAnswer;
}

export type RequestPredicate =
  | ((request: RecordedRequest, response?: ClientResponse) => boolean)
  | string;

function matchesPredicate(
  predicate: RequestPredicate,
  request: RecordedRequest,
  response?: ClientResponse,
): boolean {
  if (typeof predicate === "string") {
    return matchesUrl(predicate, request.url);
  }
  return predicate(request, response);
}

/**
 * Per-application outbound HTTP fake for deterministic zero-network testing.
 * Install on an `Application` with `HttpFake.on(app)` or inside a scope with `Http.fake(...)`.
 */
export class HttpFake {
  private readonly rules: FakeRule[] = [];
  private readonly allowedStrays: string[] = [];
  private readonly exchanges: RecordedExchange[] = [];
  private preventStrays = false;

  /** Installs a fresh `HttpFake` on `app` (isolated to that `Application` instance). */
  static on(app: Application): HttpFake {
    const fake = new HttpFake();
    app.call(() => HTTP_CLIENT_KEY.get().installFake(fake));
    return fake;
  }

  static status(
    code: number,
    headers: Record<string, string | readonly string[]> = {},
  ): FakeResponse {
    return FakeResponse.status(code, headers);
  }

  static text(
    body: string,
    status = 200,
    headers: Record<string, string | readonly string[]> = {},
  ): FakeResponse {
    return FakeResponse.text(body, status, headers);
  }

  static json(
    value: unknown,
    status = 200,
    headers: Record<string, string | readonly string[]> = {},
  ): FakeResponse {
    return FakeResponse.json(value, status, headers);
  }

  static response(
    body?: unknown,
    status = 200,
    headers: Record<string, string | readonly string[]> = {},
  ): FakeResponse {
    if (body === undefined || body === null) {
      return FakeResponse.status(status, headers);
    }
    if (body instanceof Uint8Array) {
      return new FakeResponse(status, body, headers);
    }
    if (typeof body === "string") {
      return FakeResponse.text(body, status, headers);
    }
    return FakeResponse.json(body, status, headers);
  }

  static failedConnection(message = "connection failed (faked)"): FakeConnectionFailure {
    return new FakeConnectionFailure(message, false);
  }

  static timeoutFailure(message = "request timed out (faked)"): FakeConnectionFailure {
    return new FakeConnectionFailure(message, true);
  }

  static sequence(...answers: FakeAnswer[]): FakeSequence {
    return new FakeSequence(answers);
  }

  static callback(
    fn: (request: RecordedRequest) => FakeAnswer | Promise<FakeAnswer>,
  ): FakeCallback {
    return new FakeCallback(fn);
  }

  /** Registers a URL wildcard pattern (`*` matches anything). First matching pattern wins. */
  respond(pattern: string, answer: FakeAnswer): this {
    this.rules.push({ pattern, answer });
    return this;
  }

  /** Causes any request not matching a registered pattern to throw `StrayRequestError`. */
  preventStrayRequests(prevent = true): this {
    this.preventStrays = prevent;
    return this;
  }

  /** Permits requests matching `patterns` to hit the real network even when `preventStrayRequests()` is active. */
  allowStrayRequests(...patterns: string[]): this {
    for (const p of patterns) {
      this.allowedStrays.push(p);
    }
    return this;
  }

  /**
   * Resolves a faked response for `request`, or returns `undefined` when explicitly allowed
   * through to the real network via `allowStrayRequests(...)`.
   */
  async handle(request: RecordedRequest): Promise<ClientResponse | undefined> {
    for (const rule of this.rules) {
      if (matchesUrl(rule.pattern, request.url)) {
        return this.evaluate(request, rule.answer);
      }
    }
    for (const allowed of this.allowedStrays) {
      if (matchesUrl(allowed, request.url)) {
        return undefined;
      }
    }
    if (this.preventStrays) {
      throw new StrayRequestError(`unexpected HTTP request: ${request.method} ${request.url}`);
    }
    const ok = FakeResponse.status(200).toClientResponse(request.url);
    this.exchanges.push({ request, response: ok });
    return ok;
  }

  private async evaluate(request: RecordedRequest, answer: FakeAnswer): Promise<ClientResponse> {
    switch (answer.kind) {
      case "response": {
        const cr = answer.toClientResponse(request.url);
        this.exchanges.push({ request, response: cr });
        return cr;
      }
      case "connection_failure": {
        this.exchanges.push({ request, response: undefined });
        throw new HttpConnectionError(answer.message, answer.isTimeout);
      }
      case "sequence": {
        const nextAnswer = answer.next(request.method, request.url);
        return this.evaluate(request, nextAnswer);
      }
      case "callback": {
        const result = await answer.handler(request);
        return this.evaluate(request, result);
      }
    }
  }

  // ---- Assertions ------------------------------------------------------------------------

  assertSent(predicate: RequestPredicate): this {
    for (const e of this.exchanges) {
      if (matchesPredicate(predicate, e.request, e.response)) {
        return this;
      }
    }
    throw new Error(
      `expected an HTTP request matching predicate, but none of ${this.exchanges.length} recorded request(s) matched`,
    );
  }

  assertSentInOrder(predicates: readonly RequestPredicate[]): this {
    if (this.exchanges.length !== predicates.length) {
      throw new Error(
        `expected ${predicates.length} HTTP request(s) in order, but got ${this.exchanges.length}`,
      );
    }
    for (let i = 0; i < predicates.length; i++) {
      const ex = this.exchanges[i]!;
      const pred = predicates[i]!;
      if (!matchesPredicate(pred, ex.request, ex.response)) {
        throw new Error(
          `expected HTTP request #${i + 1} (${ex.request.method} ${ex.request.url}) to match order predicate #${i + 1}`,
        );
      }
    }
    return this;
  }

  assertNotSent(predicate: RequestPredicate): this {
    for (const e of this.exchanges) {
      if (matchesPredicate(predicate, e.request, e.response)) {
        throw new Error(
          `expected no HTTP request matching predicate, but found ${e.request.method} ${e.request.url}`,
        );
      }
    }
    return this;
  }

  assertSentCount(expected: number): this {
    if (this.exchanges.length !== expected) {
      throw new Error(
        `expected ${expected} HTTP request(s) to be sent, but got ${this.exchanges.length}`,
      );
    }
    return this;
  }

  assertNothingSent(): this {
    return this.assertSentCount(0);
  }

  sent(): readonly RecordedRequest[] {
    return this.exchanges.map((e) => e.request);
  }

  recorded(): readonly RecordedExchange[] {
    return [...this.exchanges];
  }

  clear(): this {
    this.exchanges.length = 0;
    return this;
  }
}
