import type { HttpMethod } from "../http/types.js";
import {
  type FakeAnswer,
  FakeResponse,
  FakeSequence,
  HttpFake,
  type RequestPredicate,
} from "./fake.js";
import {
  type AfterResponseHook,
  type BeforeSendingHook,
  PendingRequest,
  type RetryWhenPredicate,
} from "./pending-request.js";
import { HttpPool } from "./pool.js";
import type { ClientResponse, StreamedResponse } from "./response.js";
import { resolveHttpClientService } from "./service.js";
import type {
  Attachment,
  QueryParams,
  QueryParamValue,
  RecordedExchange,
  RecordedRequest,
} from "./types.js";

function getActiveFake(caller: string): HttpFake {
  const fake = resolveHttpClientService().fakeInstance();
  if (!fake) {
    throw new Error(`Http.${caller}() requires Http.fake() or HttpFake.on(app) to be installed first`);
  }
  return fake;
}

function getOrInstallFake(): HttpFake {
  const service = resolveHttpClientService();
  let fake = service.fakeInstance();
  if (!fake) {
    fake = new HttpFake();
    service.installFake(fake);
  }
  return fake;
}

/**
 * Laravel-style outbound HTTP client facade (`Http.withToken(...)`, `Http.get(...)`,
 * `Http.pool(...)`, `Http.fake(...)`).
 *
 * Uses the active `Application`'s `HttpClientService` when inside an ambient scope (`app.handle`,
 * `app.call`) for zero-leakage test isolation, and works standalone with defaults outside an app.
 */
export const Http = {
  pending(): PendingRequest {
    return PendingRequest.defaults();
  },

  // ---- Fluent builder entrypoints --------------------------------------------------------

  baseUrl(url: string): PendingRequest {
    return PendingRequest.defaults().baseUrl(url);
  },

  withUrlParameters(params: Readonly<Record<string, string | number>>): PendingRequest {
    return PendingRequest.defaults().withUrlParameters(params);
  },

  urlParameters(params: Readonly<Record<string, string | number>>): PendingRequest {
    return PendingRequest.defaults().urlParameters(params);
  },

  withQueryParameters(params: QueryParams): PendingRequest {
    return PendingRequest.defaults().withQueryParameters(params);
  },

  query(nameOrMap: string | QueryParams, value?: QueryParamValue): PendingRequest {
    if (typeof nameOrMap === "string") {
      return PendingRequest.defaults().query(nameOrMap, value!);
    }
    return PendingRequest.defaults().query(nameOrMap);
  },

  withHeader(name: string, value: string): PendingRequest {
    return PendingRequest.defaults().withHeader(name, value);
  },

  header(name: string, value: string): PendingRequest {
    return PendingRequest.defaults().header(name, value);
  },

  withHeaders(map: Readonly<Record<string, string>>): PendingRequest {
    return PendingRequest.defaults().withHeaders(map);
  },

  headers(map: Readonly<Record<string, string>>): PendingRequest {
    return PendingRequest.defaults().headers(map);
  },

  replaceHeaders(map: Readonly<Record<string, string>>): PendingRequest {
    return PendingRequest.defaults().replaceHeaders(map);
  },

  accept(contentType: string): PendingRequest {
    return PendingRequest.defaults().accept(contentType);
  },

  acceptJson(): PendingRequest {
    return PendingRequest.defaults().acceptJson();
  },

  withToken(token: string, type = "Bearer"): PendingRequest {
    return PendingRequest.defaults().withToken(token, type);
  },

  token(token: string, type = "Bearer"): PendingRequest {
    return PendingRequest.defaults().token(token, type);
  },

  withBasicAuth(user: string, pass: string): PendingRequest {
    return PendingRequest.defaults().withBasicAuth(user, pass);
  },

  basicAuth(user: string, pass: string): PendingRequest {
    return PendingRequest.defaults().basicAuth(user, pass);
  },

  withUserAgent(ua: string): PendingRequest {
    return PendingRequest.defaults().withUserAgent(ua);
  },

  userAgent(ua: string): PendingRequest {
    return PendingRequest.defaults().userAgent(ua);
  },

  withCookies(cookies: Readonly<Record<string, string>>, domain?: string): PendingRequest {
    return PendingRequest.defaults().withCookies(cookies, domain);
  },

  redactUrl(): PendingRequest {
    return PendingRequest.defaults().redactUrl();
  },

  asJson(): PendingRequest {
    return PendingRequest.defaults().asJson();
  },

  asForm(): PendingRequest {
    return PendingRequest.defaults().asForm();
  },

  asMultipart(): PendingRequest {
    return PendingRequest.defaults().asMultipart();
  },

  contentType(ct: string): PendingRequest {
    return PendingRequest.defaults().contentType(ct);
  },

  json(payload: unknown): PendingRequest {
    return PendingRequest.defaults().json(payload);
  },

  form(fields: Readonly<Record<string, string | number | boolean>>): PendingRequest {
    return PendingRequest.defaults().form(fields);
  },

  attach(
    field: string,
    attachmentOrContent: Attachment | Uint8Array | string,
    filename?: string,
    contentType?: string,
  ): PendingRequest {
    if (typeof attachmentOrContent === "string" || attachmentOrContent instanceof Uint8Array) {
      return PendingRequest.defaults().attach(
        field,
        attachmentOrContent,
        filename ?? field,
        contentType,
      );
    }
    return PendingRequest.defaults().attach(field, attachmentOrContent);
  },

  withBody(content: Uint8Array | string, contentType?: string): PendingRequest {
    return PendingRequest.defaults().withBody(content, contentType);
  },

  body(content: Uint8Array | string, contentType?: string): PendingRequest {
    return PendingRequest.defaults().body(content, contentType);
  },

  bodyFile(path: string, contentType?: string): PendingRequest {
    return PendingRequest.defaults().bodyFile(path, contentType);
  },

  timeout(ms: number): PendingRequest {
    return PendingRequest.defaults().timeout(ms);
  },

  connectTimeout(ms: number): PendingRequest {
    return PendingRequest.defaults().connectTimeout(ms);
  },

  totalTimeout(ms: number): PendingRequest {
    return PendingRequest.defaults().totalTimeout(ms);
  },

  withoutRedirecting(): PendingRequest {
    return PendingRequest.defaults().withoutRedirecting();
  },

  maxRedirects(n: number): PendingRequest {
    return PendingRequest.defaults().maxRedirects(n);
  },

  sink(filePath: string): PendingRequest {
    return PendingRequest.defaults().sink(filePath);
  },

  retry(attempts: number, waitsMs?: number | readonly number[]): PendingRequest {
    return PendingRequest.defaults().retry(attempts, waitsMs);
  },

  retryWhen(predicate: RetryWhenPredicate): PendingRequest {
    return PendingRequest.defaults().retryWhen(predicate);
  },

  ensureSuccessful(): PendingRequest {
    return PendingRequest.defaults().ensureSuccessful();
  },

  beforeSending(fn: BeforeSendingHook): PendingRequest {
    return PendingRequest.defaults().beforeSending(fn);
  },

  afterResponse(fn: AfterResponseHook): PendingRequest {
    return PendingRequest.defaults().afterResponse(fn);
  },

  // ---- Direct execution ------------------------------------------------------------------

  get(url: string, query?: QueryParams): Promise<ClientResponse> {
    return PendingRequest.defaults().get(url, query);
  },

  post(url: string, body?: unknown): Promise<ClientResponse> {
    return PendingRequest.defaults().post(url, body);
  },

  put(url: string, body?: unknown): Promise<ClientResponse> {
    return PendingRequest.defaults().put(url, body);
  },

  patch(url: string, body?: unknown): Promise<ClientResponse> {
    return PendingRequest.defaults().patch(url, body);
  },

  delete(url: string, body?: unknown): Promise<ClientResponse> {
    return PendingRequest.defaults().delete(url, body);
  },

  head(url: string): Promise<ClientResponse> {
    return PendingRequest.defaults().head(url);
  },

  send(method: HttpMethod, url: string): Promise<ClientResponse> {
    return PendingRequest.defaults().send(method, url);
  },

  getJson<T = unknown>(url: string, query?: QueryParams): Promise<T> {
    return PendingRequest.defaults().getJson<T>(url, query);
  },

  postJson<T = unknown>(url: string, body?: unknown): Promise<T> {
    return PendingRequest.defaults().postJson<T>(url, body);
  },

  putJson<T = unknown>(url: string, body?: unknown): Promise<T> {
    return PendingRequest.defaults().putJson<T>(url, body);
  },

  patchJson<T = unknown>(url: string, body?: unknown): Promise<T> {
    return PendingRequest.defaults().patchJson<T>(url, body);
  },

  deleteJson<T = unknown>(url: string): Promise<T> {
    return PendingRequest.defaults().deleteJson<T>(url);
  },

  stream(method: HttpMethod, url: string): Promise<StreamedResponse> {
    return PendingRequest.defaults().stream(method, url);
  },

  // ---- Concurrent request pool -----------------------------------------------------------

  /**
   * Executes multiple outbound HTTP requests concurrently via `Promise.all` and returns a keyed
   * map of `ClientResponse` results.
   */
  async pool(
    fn: (pool: HttpPool) => unknown,
  ): Promise<Record<string, ClientResponse>> {
    const pool = new HttpPool();
    await fn(pool);
    return pool.settle();
  },

  // ---- Fake shortcuts --------------------------------------------------------------------

  fake(
    rules?:
      | Record<string, FakeAnswer>
      | ((request: RecordedRequest) => FakeAnswer | Promise<FakeAnswer>),
  ): HttpFake {
    const service = resolveHttpClientService();
    const fake = new HttpFake();
    if (typeof rules === "function") {
      fake.respond("*", HttpFake.callback(rules));
    } else if (rules) {
      for (const [pattern, answer] of Object.entries(rules)) {
        fake.respond(pattern, answer);
      }
    }
    service.installFake(fake);
    return fake;
  },

  clearFake(): void {
    resolveHttpClientService().clearFake();
  },

  preventStrayRequests(prevent = true): HttpFake {
    return getOrInstallFake().preventStrayRequests(prevent);
  },

  allowStrayRequests(...patterns: string[]): HttpFake {
    return getOrInstallFake().allowStrayRequests(...patterns);
  },

  response(
    body?: unknown,
    status = 200,
    headers: Record<string, string | readonly string[]> = {},
  ): FakeResponse {
    return HttpFake.response(body, status, headers);
  },

  sequence(...answers: FakeAnswer[]): FakeSequence {
    return HttpFake.sequence(...answers);
  },

  assertSent(predicate: RequestPredicate): HttpFake {
    return getActiveFake("assertSent").assertSent(predicate);
  },

  assertSentInOrder(predicates: readonly RequestPredicate[]): HttpFake {
    return getActiveFake("assertSentInOrder").assertSentInOrder(predicates);
  },

  assertNotSent(predicate: RequestPredicate): HttpFake {
    return getActiveFake("assertNotSent").assertNotSent(predicate);
  },

  assertSentCount(expected: number): HttpFake {
    return getActiveFake("assertSentCount").assertSentCount(expected);
  },

  assertNothingSent(): HttpFake {
    return getActiveFake("assertNothingSent").assertNothingSent();
  },

  recorded(): readonly RecordedExchange[] {
    return getActiveFake("recorded").recorded();
  },
} as const;
