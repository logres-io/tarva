import { randomUUID } from "node:crypto";
import { mkdir, readFile, writeFile } from "node:fs/promises";
import { dirname } from "node:path";
import type { Clock } from "../clock.js";
import type { HttpMethod } from "../http/types.js";
import { Context } from "../scope.js";
import { HttpConnectionError, HttpStatusError } from "./errors.js";
import { ClientResponse, StreamedResponse } from "./response.js";
import { type HttpClientService, resolveHttpClientService } from "./service.js";
import {
  Attachment,
  type MultipartFile,
  OutgoingRequest,
  type QueryParams,
  type QueryParamValue,
  RecordedRequest,
} from "./types.js";
import { expandUrlTemplate, sanitizeUrl } from "./url-matcher.js";

const UTF8_ENCODER = new TextEncoder();
const DEFAULT_TIMEOUT_MS = 30_000;
const DEFAULT_CONNECT_TIMEOUT_MS = 10_000;
const DEFAULT_MAX_REDIRECTS = 20;
const DEFAULT_USER_AGENT = "Tarva/0.1";

export type BeforeSendingHook = (request: OutgoingRequest) => void | Promise<void>;
export type AfterResponseHook = (
  response: ClientResponse,
  request: OutgoingRequest,
) => void | Promise<void>;
export type RetryWhenPredicate = (
  error: unknown,
  response?: ClientResponse,
  attempt?: number,
) => boolean;

interface CookieEntry {
  readonly name: string;
  readonly value: string;
  readonly domain: string | undefined;
}

type BodyFormat = "json" | "form" | "multipart";

interface PendingRequestState {
  readonly baseUrl: string | undefined;
  readonly urlParams: Readonly<Record<string, string | number>>;
  readonly queryParams: ReadonlyArray<readonly [string, string]>;
  readonly headers: Readonly<Record<string, string>>;
  readonly cookies: readonly CookieEntry[];
  readonly bodyFormat: BodyFormat | undefined;
  readonly formFields: Readonly<Record<string, string>>;
  readonly attachments: ReadonlyArray<{ readonly field: string; readonly attachment: Attachment }>;
  readonly rawBody: Uint8Array | undefined;
  readonly bodyFilePath: string | undefined;
  readonly bodyContentType: string | undefined;
  readonly timeoutMs: number;
  readonly connectTimeoutMs: number;
  readonly totalTimeoutMs: number | undefined;
  readonly followRedirects: boolean;
  readonly maxRedirects: number;
  readonly sinkPath: string | undefined;
  readonly maxAttempts: number;
  readonly retryWaitsMs: readonly number[];
  readonly retryWhen: RetryWhenPredicate | undefined;
  readonly ensureSuccessful: boolean;
  readonly redactUrl: boolean;
  readonly beforeHooks: readonly BeforeSendingHook[];
  readonly afterHooks: readonly AfterResponseHook[];
  readonly poolRecorder: ((promise: Promise<ClientResponse>) => void) | undefined;
}

const DEFAULT_STATE: PendingRequestState = {
  baseUrl: undefined,
  urlParams: {},
  queryParams: [],
  headers: { "User-Agent": DEFAULT_USER_AGENT },
  cookies: [],
  bodyFormat: undefined,
  formFields: {},
  attachments: [],
  rawBody: undefined,
  bodyFilePath: undefined,
  bodyContentType: undefined,
  timeoutMs: DEFAULT_TIMEOUT_MS,
  connectTimeoutMs: DEFAULT_CONNECT_TIMEOUT_MS,
  totalTimeoutMs: undefined,
  followRedirects: true,
  maxRedirects: DEFAULT_MAX_REDIRECTS,
  sinkPath: undefined,
  maxAttempts: 1,
  retryWaitsMs: [],
  retryWhen: undefined,
  ensureSuccessful: false,
  redactUrl: false,
  beforeHooks: [],
  afterHooks: [],
  poolRecorder: undefined,
};

/**
 * Immutable fluent builder for outbound HTTP requests.
 * Every configuration method returns a new `PendingRequest`, making templates safe to store and
 * reuse across concurrent requests.
 */
export class PendingRequest {
  private readonly state: PendingRequestState;

  constructor(state: PendingRequestState = DEFAULT_STATE) {
    this.state = state;
  }

  static defaults(): PendingRequest {
    return new PendingRequest(DEFAULT_STATE);
  }

  /** @internal */
  static withPoolRecorder(recorder: (promise: Promise<ClientResponse>) => void): PendingRequest {
    return new PendingRequest({ ...DEFAULT_STATE, poolRecorder: recorder });
  }

  private with(patch: Partial<PendingRequestState>): PendingRequest {
    return new PendingRequest({ ...this.state, ...patch });
  }

  // ---- URL & parameters ------------------------------------------------------------------

  baseUrl(url: string): PendingRequest {
    return this.with({ baseUrl: url });
  }

  withUrlParameters(params: Readonly<Record<string, string | number>>): PendingRequest {
    return this.with({ urlParams: { ...this.state.urlParams, ...params } });
  }

  urlParameters(params: Readonly<Record<string, string | number>>): PendingRequest {
    return this.withUrlParameters(params);
  }

  withQueryParameters(params: QueryParams): PendingRequest {
    const next = [...this.state.queryParams];
    for (const [k, v] of Object.entries(params)) {
      appendQueryEntries(next, k, v);
    }
    return this.with({ queryParams: next });
  }

  query(name: string, value: QueryParamValue): PendingRequest;
  query(params: QueryParams): PendingRequest;
  query(nameOrMap: string | QueryParams, value?: QueryParamValue): PendingRequest {
    if (typeof nameOrMap === "string") {
      if (value === undefined) return this;
      const next = [...this.state.queryParams];
      appendQueryEntries(next, nameOrMap, value);
      return this.with({ queryParams: next });
    }
    return this.withQueryParameters(nameOrMap);
  }

  // ---- Headers & authentication ----------------------------------------------------------

  withHeader(name: string, value: string): PendingRequest {
    const next: Record<string, string> = {};
    const lower = name.toLowerCase();
    for (const [k, v] of Object.entries(this.state.headers)) {
      if (k.toLowerCase() !== lower) next[k] = v;
    }
    next[name] = value;
    return this.with({ headers: next });
  }

  header(name: string, value: string): PendingRequest {
    return this.withHeader(name, value);
  }

  withHeaders(map: Readonly<Record<string, string>>): PendingRequest {
    let cur: PendingRequest = this;
    for (const [k, v] of Object.entries(map)) {
      cur = cur.withHeader(k, v);
    }
    return cur;
  }

  headers(map: Readonly<Record<string, string>>): PendingRequest {
    return this.withHeaders(map);
  }

  replaceHeaders(map: Readonly<Record<string, string>>): PendingRequest {
    const next: Record<string, string> = {};
    for (const [k, v] of Object.entries(map)) {
      next[k] = v;
    }
    return this.with({ headers: next });
  }

  accept(contentType: string): PendingRequest {
    return this.withHeader("Accept", contentType);
  }

  acceptJson(): PendingRequest {
    return this.accept("application/json");
  }

  withToken(token: string, type = "Bearer"): PendingRequest {
    return this.withHeader("Authorization", `${type} ${token}`);
  }

  token(token: string, type = "Bearer"): PendingRequest {
    return this.withToken(token, type);
  }

  withBasicAuth(user: string, pass: string): PendingRequest {
    const encoded = Buffer.from(`${user}:${pass}`, "utf8").toString("base64");
    return this.withHeader("Authorization", `Basic ${encoded}`);
  }

  basicAuth(user: string, pass: string): PendingRequest {
    return this.withBasicAuth(user, pass);
  }

  withUserAgent(ua: string): PendingRequest {
    return this.withHeader("User-Agent", ua);
  }

  userAgent(ua: string): PendingRequest {
    return this.withUserAgent(ua);
  }

  withCookies(cookies: Readonly<Record<string, string>>, domain?: string): PendingRequest {
    const next = [...this.state.cookies];
    for (const [name, value] of Object.entries(cookies)) {
      next.push({ name, value, domain });
    }
    return this.with({ cookies: next });
  }

  redactUrl(): PendingRequest {
    return this.with({ redactUrl: true });
  }

  // ---- Bodies ----------------------------------------------------------------------------

  asJson(): PendingRequest {
    return this.with({ bodyFormat: "json" }).withHeader("Content-Type", "application/json");
  }

  asForm(): PendingRequest {
    return this.with({ bodyFormat: "form" }).withHeader(
      "Content-Type",
      "application/x-www-form-urlencoded",
    );
  }

  asMultipart(): PendingRequest {
    return this.with({ bodyFormat: "multipart" });
  }

  contentType(ct: string): PendingRequest {
    return this.with({ bodyContentType: ct }).withHeader("Content-Type", ct);
  }

  json(payload: unknown): PendingRequest {
    const bytes = UTF8_ENCODER.encode(JSON.stringify(payload));
    return this.with({
      bodyFormat: "json",
      rawBody: bytes,
      bodyFilePath: undefined,
      bodyContentType: "application/json",
      formFields: {},
      attachments: [],
    });
  }

  form(fields: Readonly<Record<string, string | number | boolean>>): PendingRequest {
    const next: Record<string, string> = { ...this.state.formFields };
    for (const [k, v] of Object.entries(fields)) {
      next[k] = String(v);
    }
    return this.with({
      bodyFormat: this.state.attachments.length > 0 ? "multipart" : "form",
      formFields: next,
      rawBody: undefined,
      bodyFilePath: undefined,
    });
  }

  attach(field: string, attachment: Attachment): PendingRequest;
  attach(
    field: string,
    content: Uint8Array | string,
    filename: string,
    contentType?: string,
  ): PendingRequest;
  attach(
    field: string,
    attachmentOrContent: Attachment | Uint8Array | string,
    filename?: string,
    contentType?: string,
  ): PendingRequest {
    const att =
      attachmentOrContent instanceof Attachment
        ? attachmentOrContent
        : Attachment.of(attachmentOrContent, filename ?? field, contentType);
    return this.with({
      bodyFormat: "multipart",
      attachments: [...this.state.attachments, { field, attachment: att }],
      rawBody: undefined,
      bodyFilePath: undefined,
    });
  }

  withBody(content: Uint8Array | string, contentType?: string): PendingRequest {
    const bytes = typeof content === "string" ? UTF8_ENCODER.encode(content) : content;
    return this.with({
      rawBody: bytes,
      bodyFilePath: undefined,
      bodyContentType: contentType ?? this.state.bodyContentType,
      formFields: {},
      attachments: [],
    });
  }

  body(content: Uint8Array | string, contentType?: string): PendingRequest {
    return this.withBody(content, contentType);
  }

  bodyFile(path: string, contentType?: string): PendingRequest {
    return this.with({
      bodyFilePath: path,
      rawBody: undefined,
      bodyContentType: contentType ?? this.state.bodyContentType,
      formFields: {},
      attachments: [],
    });
  }

  // ---- Transport & resilience ------------------------------------------------------------

  timeout(ms: number): PendingRequest {
    if (ms < 0) throw new RangeError(`timeout must be non-negative, got ${ms}`);
    return this.with({ timeoutMs: ms });
  }

  connectTimeout(ms: number): PendingRequest {
    if (ms < 0) throw new RangeError(`connectTimeout must be non-negative, got ${ms}`);
    return this.with({ connectTimeoutMs: ms });
  }

  totalTimeout(ms: number): PendingRequest {
    if (ms <= 0) throw new RangeError(`totalTimeout must be positive, got ${ms}`);
    return this.with({ totalTimeoutMs: ms });
  }

  withoutRedirecting(): PendingRequest {
    return this.with({ followRedirects: false, maxRedirects: 0 });
  }

  maxRedirects(n: number): PendingRequest {
    if (n < 0) throw new RangeError(`maxRedirects must be non-negative, got ${n}`);
    return this.with({ followRedirects: n > 0, maxRedirects: n });
  }

  sink(filePath: string): PendingRequest {
    return this.with({ sinkPath: filePath });
  }

  retry(attempts: number, waitsMs?: number | readonly number[]): PendingRequest {
    if (attempts < 1) throw new RangeError(`retry attempts must be >= 1, got ${attempts}`);
    const waits =
      waitsMs === undefined
        ? []
        : typeof waitsMs === "number"
          ? [waitsMs]
          : [...waitsMs];
    return this.with({ maxAttempts: attempts, retryWaitsMs: waits });
  }

  retryWhen(predicate: RetryWhenPredicate): PendingRequest {
    return this.with({ retryWhen: predicate });
  }

  ensureSuccessful(): PendingRequest {
    return this.with({ ensureSuccessful: true });
  }

  // ---- Hooks -----------------------------------------------------------------------------

  beforeSending(fn: BeforeSendingHook): PendingRequest {
    return this.with({ beforeHooks: [...this.state.beforeHooks, fn] });
  }

  afterResponse(fn: AfterResponseHook): PendingRequest {
    return this.with({ afterHooks: [...this.state.afterHooks, fn] });
  }

  // ---- Execution -------------------------------------------------------------------------

  get(url: string, query?: QueryParams): Promise<ClientResponse> {
    const req = query ? this.withQueryParameters(query) : this;
    return req.send("GET", url);
  }

  post(url: string, body?: unknown): Promise<ClientResponse> {
    return this.applyPayloadArg(body).send("POST", url);
  }

  put(url: string, body?: unknown): Promise<ClientResponse> {
    return this.applyPayloadArg(body).send("PUT", url);
  }

  patch(url: string, body?: unknown): Promise<ClientResponse> {
    return this.applyPayloadArg(body).send("PATCH", url);
  }

  delete(url: string, body?: unknown): Promise<ClientResponse> {
    return this.applyPayloadArg(body).send("DELETE", url);
  }

  head(url: string): Promise<ClientResponse> {
    return this.send("HEAD", url);
  }

  async getJson<T = unknown>(url: string, query?: QueryParams): Promise<T> {
    const res = await this.ensureSuccessful().acceptJson().get(url, query);
    return res.json<T>();
  }

  async postJson<T = unknown>(url: string, body?: unknown): Promise<T> {
    const res = await this.ensureSuccessful().acceptJson().post(url, body);
    return res.json<T>();
  }

  async putJson<T = unknown>(url: string, body?: unknown): Promise<T> {
    const res = await this.ensureSuccessful().acceptJson().put(url, body);
    return res.json<T>();
  }

  async patchJson<T = unknown>(url: string, body?: unknown): Promise<T> {
    const res = await this.ensureSuccessful().acceptJson().patch(url, body);
    return res.json<T>();
  }

  async deleteJson<T = unknown>(url: string): Promise<T> {
    const res = await this.ensureSuccessful().acceptJson().delete(url);
    return res.json<T>();
  }

  send(method: HttpMethod, url: string): Promise<ClientResponse> {
    const promise = this.executeWithRetries(method, url);
    if (this.state.poolRecorder) {
      this.state.poolRecorder(promise);
    }
    return promise;
  }

  async stream(method: HttpMethod, url: string): Promise<StreamedResponse> {
    const service = resolveHttpClientService();
    const fullUrl = this.resolveUrl(url);
    const safeUrl = sanitizeUrl(fullUrl, this.state.redactUrl);
    const prepared = await this.preparePayload(fullUrl);
    const outgoing = new OutgoingRequest(method, fullUrl, prepared.headers, prepared.bytes);
    for (const hook of this.state.beforeHooks) {
      await hook(outgoing);
    }

    const fake = service.fakeInstance();
    if (fake) {
      const rec = new RecordedRequest(
        method,
        fullUrl,
        outgoing.headers,
        outgoing.body,
        prepared.files,
      );
      const faked = await fake.handle(rec);
      if (faked) {
        if (this.state.ensureSuccessful && !faked.successful()) {
          throw new HttpStatusError(faked);
        }
        const bytes = faked.body;
        const stream = new ReadableStream<Uint8Array>({
          start(controller) {
            if (bytes.byteLength > 0) controller.enqueue(bytes);
            controller.close();
          },
        });
        return new StreamedResponse(faked.status, faked.headers, stream, safeUrl);
      }
    }

    const res = await this.fetchWithRedirects(outgoing, safeUrl, undefined);
    const finalSafeUrl = sanitizeUrl(res.finalUrl, this.state.redactUrl);
    if (this.state.ensureSuccessful && (res.response.status < 200 || res.response.status >= 300)) {
      const errBytes = new Uint8Array(await res.response.arrayBuffer());
      throw new HttpStatusError(
        new ClientResponse(res.response.status, res.response.headers, errBytes, finalSafeUrl),
      );
    }
    return new StreamedResponse(
      res.response.status,
      res.response.headers,
      res.response.body,
      finalSafeUrl,
    );
  }

  // ---- Internals -------------------------------------------------------------------------

  private applyPayloadArg(body: unknown): PendingRequest {
    if (body === undefined) return this;
    if (body instanceof Uint8Array) {
      return this.withBody(body);
    }
    if (typeof body === "string") {
      if (this.state.bodyFormat === "json") {
        return this.json(body);
      }
      return this.withBody(body, this.state.bodyContentType ?? "text/plain; charset=utf-8");
    }
    if (
      body !== null &&
      typeof body === "object" &&
      !Array.isArray(body) &&
      (this.state.bodyFormat === "form" ||
        this.state.bodyFormat === "multipart" ||
        this.state.attachments.length > 0)
    ) {
      const fields: Record<string, string | number | boolean> = {};
      for (const [k, v] of Object.entries(body as Record<string, unknown>)) {
        if (v !== undefined && v !== null) {
          fields[k] = typeof v === "string" || typeof v === "number" || typeof v === "boolean" ? v : JSON.stringify(v);
        }
      }
      return this.form(fields);
    }
    return this.json(body);
  }

  private async executeWithRetries(method: HttpMethod, url: string): Promise<ClientResponse> {
    const service = resolveHttpClientService();
    const fullUrl = this.resolveUrl(url);
    const safeUrl = sanitizeUrl(fullUrl, this.state.redactUrl);
    const deadlineMs =
      this.state.totalTimeoutMs !== undefined
        ? service.clock.epochMillis() + this.state.totalTimeoutMs
        : undefined;

    for (let attempt = 1; ; attempt++) {
      try {
        const { response, outgoing } = await this.executeOnce(
          service,
          method,
          fullUrl,
          safeUrl,
          deadlineMs,
        );
        for (const hook of this.state.afterHooks) {
          await hook(response, outgoing);
        }

        const isStatusFailure = this.state.ensureSuccessful
          ? !response.successful()
          : this.state.maxAttempts > 1 && response.failed();

        if (isStatusFailure) {
          const statusErr = new HttpStatusError(response);
          if (attempt < this.state.maxAttempts && this.shouldRetry(statusErr, response, attempt)) {
            const waitMs = this.computeRetryWaitMs(attempt, response, service.clock, deadlineMs);
            if (waitMs !== undefined) {
              await sleepIfReal(service, waitMs);
              continue;
            }
          }
          throw statusErr;
        }

        if (this.state.sinkPath !== undefined) {
          await mkdir(dirname(this.state.sinkPath), { recursive: true });
          await writeFile(this.state.sinkPath, response.body);
        }
        return response;
      } catch (err) {
        if (err instanceof HttpConnectionError) {
          if (attempt < this.state.maxAttempts && this.shouldRetry(err, undefined, attempt)) {
            const waitMs = this.computeRetryWaitMs(attempt, undefined, service.clock, deadlineMs);
            if (waitMs !== undefined) {
              await sleepIfReal(service, waitMs);
              continue;
            }
          }
        }
        throw err;
      }
    }
  }

  private async executeOnce(
    service: HttpClientService,
    method: HttpMethod,
    fullUrl: string,
    safeUrl: string,
    deadlineMs: number | undefined,
  ): Promise<{ response: ClientResponse; outgoing: OutgoingRequest }> {
    const prepared = await this.preparePayload(fullUrl);
    const outgoing = new OutgoingRequest(method, fullUrl, prepared.headers, prepared.bytes);
    for (const hook of this.state.beforeHooks) {
      await hook(outgoing);
    }

    const fake = service.fakeInstance();
    if (fake) {
      const rec = new RecordedRequest(
        method,
        fullUrl,
        outgoing.headers,
        outgoing.body,
        prepared.files,
      );
      const faked = await fake.handle(rec);
      if (faked) {
        const cr = new ClientResponse(faked.status, faked.headers, faked.body, safeUrl);
        return { response: cr, outgoing };
      }
    }

    const { response: fetchRes, finalUrl } = await this.fetchWithRedirects(
      outgoing,
      safeUrl,
      deadlineMs,
      service.clock,
    );
    const bytes = new Uint8Array(await fetchRes.arrayBuffer());
    const finalSafeUrl = sanitizeUrl(finalUrl, this.state.redactUrl);
    return {
      response: new ClientResponse(fetchRes.status, fetchRes.headers, bytes, finalSafeUrl),
      outgoing,
    };
  }

  private async fetchWithRedirects(
    outgoing: OutgoingRequest,
    safeUrl: string,
    deadlineMs: number | undefined,
    clock?: Clock,
  ): Promise<{ response: Response; finalUrl: string }> {
    let currentUrl = outgoing.url;
    let currentMethod: HttpMethod = outgoing.method;
    let currentHeaders: Record<string, string> = { ...outgoing.headers };
    let currentBody: Uint8Array | undefined =
      outgoing.body.byteLength > 0 && currentMethod !== "GET" && currentMethod !== "HEAD"
        ? outgoing.body
        : undefined;

    const maxHops = this.state.followRedirects ? this.state.maxRedirects : 0;

    for (let hop = 0; ; hop++) {
      const effectiveTimeoutMs = this.computeAttemptTimeoutMs(deadlineMs, clock);
      if (effectiveTimeoutMs !== undefined && effectiveTimeoutMs <= 0) {
        throw new HttpConnectionError(`request to ${safeUrl} timed out`, true);
      }

      const init: RequestInit = {
        method: currentMethod,
        headers: currentHeaders,
        redirect: "manual",
      };
      if (currentBody !== undefined && currentMethod !== "GET" && currentMethod !== "HEAD") {
        init.body = currentBody as unknown as NonNullable<RequestInit["body"]>;
      }
      if (effectiveTimeoutMs !== undefined && effectiveTimeoutMs > 0) {
        init.signal = AbortSignal.timeout(effectiveTimeoutMs);
      }

      let res: Response;
      try {
        res = await fetch(currentUrl, init);
      } catch (err) {
        const isTimeout = isTimeoutError(err);
        const detail = err instanceof Error ? err.message : String(err);
        throw new HttpConnectionError(
          isTimeout
            ? `request to ${safeUrl} timed out`
            : `request to ${safeUrl} failed: ${detail}`,
          isTimeout,
          err,
        );
      }

      if (
        this.state.followRedirects &&
        isRedirectStatus(res.status) &&
        res.headers.has("location")
      ) {
        if (hop >= maxHops) {
          try {
            await res.body?.cancel();
          } catch {
            // ignore body cancellation error
          }
          throw new HttpConnectionError(
            `request to ${safeUrl} exceeded maximum redirects (${maxHops})`,
            false,
          );
        }
        const loc = res.headers.get("location")!;
        try {
          await res.body?.cancel();
        } catch {
          // ignore
        }
        const prevOrigin = safeOrigin(currentUrl);
        const nextUrl = new URL(loc, currentUrl).toString();
        const nextOrigin = safeOrigin(nextUrl);

        // Strip sensitive credentials when redirecting across origins
        if (prevOrigin !== nextOrigin) {
          for (const key of Object.keys(currentHeaders)) {
            const lower = key.toLowerCase();
            if (lower === "authorization" || lower === "cookie") {
              delete currentHeaders[key];
            }
          }
        }

        // RFC 9110 redirect method conversion
        if (
          res.status === 303 ||
          ((res.status === 301 || res.status === 302) && currentMethod === "POST")
        ) {
          currentMethod = "GET";
          currentBody = undefined;
          for (const key of Object.keys(currentHeaders)) {
            const lower = key.toLowerCase();
            if (lower === "content-type" || lower === "content-length") {
              delete currentHeaders[key];
            }
          }
        }
        currentUrl = nextUrl;
        continue;
      }

      return { response: res, finalUrl: currentUrl };
    }
  }

  private computeAttemptTimeoutMs(
    deadlineMs: number | undefined,
    clock?: Clock,
  ): number | undefined {
    let ms = this.state.timeoutMs > 0 ? this.state.timeoutMs : undefined;
    if (deadlineMs !== undefined && clock) {
      const remaining = deadlineMs - clock.epochMillis();
      ms = ms === undefined ? remaining : Math.min(ms, remaining);
    }
    return ms;
  }

  private resolveUrl(url: string): string {
    const expandedUrl = expandUrlTemplate(url, this.state.urlParams);
    let combined: string;
    if (/^https?:\/\//i.test(expandedUrl)) {
      combined = expandedUrl;
    } else if (this.state.baseUrl) {
      const expandedBase = expandUrlTemplate(this.state.baseUrl, this.state.urlParams).replace(
        /\/+$/,
        "",
      );
      if (expandedUrl === "") {
        combined = expandedBase;
      } else {
        combined = `${expandedBase}/${expandedUrl.replace(/^\/+/, "")}`;
      }
    } else {
      combined = expandedUrl;
    }

    if (this.state.queryParams.length === 0) {
      return combined;
    }
    const parsed = new URL(combined);
    for (const [k, v] of this.state.queryParams) {
      parsed.searchParams.append(k, v);
    }
    return parsed.toString();
  }

  private async preparePayload(
    fullUrl: string,
  ): Promise<{ headers: Record<string, string>; bytes: Uint8Array; files: MultipartFile[] }> {
    const hdrs: Record<string, string> = { ...this.state.headers };
    const files: MultipartFile[] = [];
    let bytes: Uint8Array;

    // Merge matching cookies into Cookie header
    if (this.state.cookies.length > 0) {
      let host = "";
      try {
        host = new URL(fullUrl).hostname.toLowerCase();
      } catch {
        host = "";
      }
      const pairs: string[] = [];
      for (const c of this.state.cookies) {
        if (!c.domain || cookieDomainMatches(host, c.domain)) {
          pairs.push(`${c.name}=${c.value}`);
        }
      }
      if (pairs.length > 0) {
        const existingKey = findHeaderKey(hdrs, "cookie");
        if (existingKey) {
          hdrs[existingKey] = `${hdrs[existingKey]}; ${pairs.join("; ")}`;
        } else {
          hdrs["Cookie"] = pairs.join("; ");
        }
      }
    }

    const hasAttachments = this.state.attachments.length > 0;
    const hasFormFields = Object.keys(this.state.formFields).length > 0;

    if (hasAttachments || (this.state.bodyFormat === "multipart" && hasFormFields)) {
      const boundary = `----TarvaBoundary${randomUUID().replaceAll("-", "")}`;
      const encoded = await encodeMultipart(boundary, this.state.formFields, this.state.attachments);
      bytes = encoded.bytes;
      files.push(...encoded.files);
      setHeaderCaseInsensitive(hdrs, "Content-Type", `multipart/form-data; boundary=${boundary}`);
    } else if (hasFormFields) {
      const sp = new URLSearchParams();
      for (const [k, v] of Object.entries(this.state.formFields)) {
        sp.append(k, v);
      }
      bytes = UTF8_ENCODER.encode(sp.toString());
      if (!findHeaderKey(hdrs, "content-type")) {
        hdrs["Content-Type"] = "application/x-www-form-urlencoded";
      }
    } else if (this.state.bodyFilePath !== undefined) {
      try {
        const buf = await readFile(this.state.bodyFilePath);
        bytes = new Uint8Array(buf.buffer, buf.byteOffset, buf.byteLength);
      } catch (err) {
        throw new HttpConnectionError(
          `failed to read body file ${this.state.bodyFilePath}`,
          false,
          err,
        );
      }
      if (this.state.bodyContentType && !findHeaderKey(hdrs, "content-type")) {
        hdrs["Content-Type"] = this.state.bodyContentType;
      }
    } else if (this.state.rawBody !== undefined) {
      bytes = this.state.rawBody;
      if (this.state.bodyContentType && !findHeaderKey(hdrs, "content-type")) {
        hdrs["Content-Type"] = this.state.bodyContentType;
      }
    } else {
      bytes = new Uint8Array(0);
    }

    // Automatic W3C traceparent injection from request/task Context
    if (!findHeaderKey(hdrs, "traceparent")) {
      const traceId = Context.get<string>("trace_id");
      if (typeof traceId === "string" && traceId.length > 0) {
        const spanId = Context.get<string>("span_id");
        const effectiveSpan =
          typeof spanId === "string" && spanId.length > 0 ? spanId : "0000000000000001";
        hdrs["traceparent"] = `00-${traceId}-${effectiveSpan}-01`;
      }
    }

    return { headers: hdrs, bytes, files };
  }

  private shouldRetry(
    error: unknown,
    response: ClientResponse | undefined,
    attempt: number,
  ): boolean {
    if (!this.state.retryWhen) return true;
    return this.state.retryWhen(error, response, attempt);
  }

  private computeRetryWaitMs(
    attempt: number,
    response: ClientResponse | undefined,
    clock: Clock,
    deadlineMs: number | undefined,
  ): number | undefined {
    let waitMs = 0;
    if (this.state.retryWaitsMs.length > 0) {
      const idx = Math.min(attempt - 1, this.state.retryWaitsMs.length - 1);
      waitMs = this.state.retryWaitsMs[idx]!;
    }
    if (response && (response.status === 429 || response.status === 503)) {
      const retryAfterMs = parseRetryAfterMs(response.header("retry-after"), clock);
      if (retryAfterMs !== undefined && retryAfterMs > waitMs) {
        waitMs = retryAfterMs;
      }
    }
    if (deadlineMs !== undefined) {
      const remaining = deadlineMs - clock.epochMillis();
      if (remaining < 0 || waitMs > remaining) {
        return undefined;
      }
    } else if (this.state.timeoutMs > 0 && waitMs > this.state.timeoutMs) {
      return undefined;
    }
    return waitMs;
  }
}

function appendQueryEntries(
  out: Array<readonly [string, string]>,
  key: string,
  value: QueryParamValue,
): void {
  if (Array.isArray(value)) {
    for (const item of value) {
      out.push([key, String(item)]);
    }
  } else {
    out.push([key, String(value)]);
  }
}

function findHeaderKey(headers: Record<string, string>, lowerName: string): string | undefined {
  for (const k of Object.keys(headers)) {
    if (k.toLowerCase() === lowerName) return k;
  }
  return undefined;
}

function setHeaderCaseInsensitive(
  headers: Record<string, string>,
  name: string,
  value: string,
): void {
  const lower = name.toLowerCase();
  for (const k of Object.keys(headers)) {
    if (k.toLowerCase() === lower) delete headers[k];
  }
  headers[name] = value;
}

function cookieDomainMatches(host: string, domain: string): boolean {
  const cleanDomain = domain.toLowerCase().replace(/^\./, "");
  return host === cleanDomain || host.endsWith(`.${cleanDomain}`);
}

function isRedirectStatus(status: number): boolean {
  return status === 301 || status === 302 || status === 303 || status === 307 || status === 308;
}

function safeOrigin(url: string): string {
  try {
    return new URL(url).origin;
  } catch {
    return "";
  }
}

function isTimeoutError(err: unknown): boolean {
  if (!(err instanceof Error)) return false;
  if (err.name === "TimeoutError" || err.name === "AbortError") return true;
  const code = (err as { code?: unknown }).code;
  if (code === "ABORT_ERR" || code === "ETIMEDOUT" || code === "UND_ERR_HEADERS_TIMEOUT" || code === "UND_ERR_BODY_TIMEOUT") {
    return true;
  }
  const cause = (err as { cause?: unknown }).cause;
  return cause !== undefined && cause !== err ? isTimeoutError(cause) : false;
}

export function parseRetryAfterMs(header: string | undefined, clock: Clock): number | undefined {
  if (!header) return undefined;
  const trimmed = header.trim();
  if (trimmed === "") return undefined;
  if (/^\d+$/.test(trimmed)) {
    return Math.max(0, Number.parseInt(trimmed, 10) * 1000);
  }
  const parsedMs = Date.parse(trimmed);
  if (!Number.isNaN(parsedMs)) {
    return Math.max(0, parsedMs - clock.epochMillis());
  }
  return undefined;
}

async function sleepIfReal(service: HttpClientService, waitMs: number): Promise<void> {
  if (service.isFaked() || waitMs <= 0) return;
  await new Promise<void>((resolve) => setTimeout(resolve, waitMs));
}

async function encodeMultipart(
  boundary: string,
  fields: Readonly<Record<string, string>>,
  attachments: ReadonlyArray<{ readonly field: string; readonly attachment: Attachment }>,
): Promise<{ bytes: Uint8Array; files: MultipartFile[] }> {
  const chunks: Uint8Array[] = [];
  const files: MultipartFile[] = [];
  const pushStr = (s: string) => chunks.push(UTF8_ENCODER.encode(s));

  for (const [name, value] of Object.entries(fields)) {
    pushStr(`--${boundary}\r\n`);
    pushStr(`Content-Disposition: form-data; name="${escapeQuotes(name)}"\r\n\r\n`);
    pushStr(`${value}\r\n`);
  }

  for (const { field, attachment } of attachments) {
    let fileBytes: Uint8Array;
    if (attachment.bytes !== undefined) {
      fileBytes = attachment.bytes;
    } else if (attachment.filePath !== undefined) {
      try {
        const buf = await readFile(attachment.filePath);
        fileBytes = new Uint8Array(buf.buffer, buf.byteOffset, buf.byteLength);
      } catch (err) {
        throw new HttpConnectionError(
          `failed to read attachment file ${attachment.filePath}`,
          false,
          err,
        );
      }
    } else {
      fileBytes = new Uint8Array(0);
    }

    const ct = attachment.contentType ?? "application/octet-stream";
    files.push({
      field,
      filename: attachment.filename,
      contentType: ct,
      bytes: fileBytes,
    });

    pushStr(`--${boundary}\r\n`);
    pushStr(
      `Content-Disposition: form-data; name="${escapeQuotes(field)}"; filename="${escapeQuotes(attachment.filename)}"\r\n`,
    );
    pushStr(`Content-Type: ${ct}\r\n\r\n`);
    chunks.push(fileBytes);
    pushStr("\r\n");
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
  return { bytes: out, files };
}

function escapeQuotes(s: string): string {
  return s.replaceAll("\\", "\\\\").replaceAll('"', '\\"');
}
