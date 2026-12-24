import type { Application, HttpMethod, TarvaResponse, UploadedFile } from "@tarvajs/core";
import { encodeMultipartFormData, TarvaRequest } from "@tarvajs/core";
import { AssertableJson, deepEqual } from "./assertable-json.js";

const UTF8_ENCODER = new TextEncoder();
const PRINCIPAL_ATTR = "tarva.principal";
const SESSION_ATTR = "tarva.session";
const SESSION_SEED_ATTR = "tarva.testing.sessionSeed";

export type JsonStructure =
  | readonly (string | { readonly [key: string]: JsonStructure })[]
  | { readonly [key: string]: JsonStructure };

export interface SessionSnapshot {
  readonly values: Record<string, unknown>;
  readonly flash: Record<string, unknown>;
  readonly incomingFlash: Record<string, unknown>;
}

interface SessionLike {
  _serialize?(): { values: Record<string, unknown>; flash: Record<string, unknown> };
  _incomingFlash?(): Record<string, unknown>;
  get?(key: string): unknown;
}

export class TestResponse {
  private cachedText?: string;

  constructor(
    readonly response: TarvaResponse,
    private readonly rawBytes: Uint8Array,
    private readonly sessionSnapshot?: SessionSnapshot,
  ) {}

  get status(): number {
    return this.response.status;
  }

  header(name: string): string | undefined {
    return this.response.header(name);
  }

  headersAll(name: string): string[] {
    return this.response.headersAll(name);
  }

  bytes(): Uint8Array {
    return this.rawBytes;
  }

  text(): string {
    if (this.cachedText === undefined) {
      this.cachedText = new TextDecoder().decode(this.rawBytes);
    }
    return this.cachedText;
  }

  json<T = unknown>(): T {
    return JSON.parse(this.text()) as T;
  }

  assertStatus(expected: number): this {
    if (this.status !== expected) {
      throw new Error(`expected status ${expected}, got ${this.status}\nbody: ${this.text()}`);
    }
    return this;
  }

  assertOk(): this {
    return this.assertStatus(200);
  }

  assertCreated(): this {
    return this.assertStatus(201);
  }

  assertNoContent(): this {
    return this.assertStatus(204);
  }

  assertRedirect(location?: string): this {
    if (this.status < 300 || this.status >= 400) {
      throw new Error(
        `expected a redirect status (3xx), got ${this.status}\nbody: ${this.text()}`,
      );
    }
    if (location !== undefined) {
      const actual = this.header("location");
      if (actual !== location) {
        throw new Error(`expected redirect Location '${location}', got '${actual}'`);
      }
    }
    return this;
  }

  assertUnauthorized(): this {
    return this.assertStatus(401);
  }

  assertForbidden(): this {
    return this.assertStatus(403);
  }

  assertNotFound(): this {
    return this.assertStatus(404);
  }

  assertUnprocessable(): this {
    return this.assertStatus(422);
  }

  assertSee(needle: string): this {
    const body = this.text();
    if (!body.includes(needle)) {
      throw new Error(`expected response body to contain ${JSON.stringify(needle)}\nactual: ${body}`);
    }
    return this;
  }

  assertDontSee(needle: string): this {
    const body = this.text();
    if (body.includes(needle)) {
      throw new Error(`expected response body NOT to contain ${JSON.stringify(needle)}\nactual: ${body}`);
    }
    return this;
  }

  assertSeeInOrder(values: readonly string[]): this {
    const body = this.text();
    let cursor = 0;
    for (const val of values) {
      const idx = body.indexOf(val, cursor);
      if (idx === -1) {
        throw new Error(
          `expected response body to contain ${JSON.stringify(val)} in order after index ${cursor}\nactual: ${body}`,
        );
      }
      cursor = idx + val.length;
    }
    return this;
  }

  assertSeeText(text: string): this {
    const stripped = unescapeHtmlAttr(this.text().replace(/<[^>]*>/g, ""));
    if (!stripped.includes(text)) {
      throw new Error(
        `expected response text (HTML stripped) to contain ${JSON.stringify(text)}\nactual text: ${stripped}`,
      );
    }
    return this;
  }

  assertHeader(name: string, expected: string): this {
    const actual = this.header(name);
    if (actual !== expected) {
      throw new Error(`expected header '${name}' to be '${expected}', got '${actual}'`);
    }
    return this;
  }

  assertHeaderMissing(name: string): this {
    const actual = this.header(name);
    if (actual !== undefined) {
      throw new Error(`expected header '${name}' to be missing, got '${actual}'`);
    }
    return this;
  }

  assertCookie(name: string, value?: string): this {
    const parsed = parseSetCookies(this.headersAll("set-cookie"));
    const cookie = parsed.get(name);
    if (!cookie || cookie.expired) {
      throw new Error(`expected response to set cookie '${name}', but it was missing or expired`);
    }
    if (value !== undefined && cookie.value !== value) {
      throw new Error(`expected cookie '${name}' to be '${value}', got '${cookie.value}'`);
    }
    return this;
  }

  assertCookieMissing(name: string): this {
    const parsed = parseSetCookies(this.headersAll("set-cookie"));
    const cookie = parsed.get(name);
    if (cookie && !cookie.expired) {
      throw new Error(`expected cookie '${name}' to be missing, got '${cookie.value}'`);
    }
    return this;
  }

  assertSessionHas(
    key: string,
    value?: unknown | ((actual: unknown) => boolean),
  ): this {
    const snap = this.requireSessionSnapshot();
    const fromFlash = lookupSessionKey(snap.flash, key);
    const fromValues = lookupSessionKey(snap.values, key);
    const fromIncoming = lookupSessionKey(snap.incomingFlash, key);
    if (!fromFlash.found && !fromValues.found && !fromIncoming.found) {
      throw new Error(
        `expected session to have key '${key}', but it was missing (keys: ${JSON.stringify([...new Set([...Object.keys(snap.values), ...Object.keys(snap.flash), ...Object.keys(snap.incomingFlash)])])})`,
      );
    }
    if (value !== undefined) {
      const actual = fromFlash.found
        ? fromFlash.value
        : fromValues.found
          ? fromValues.value
          : fromIncoming.value;
      if (typeof value === "function") {
        const ok = (value as (v: unknown) => boolean)(actual);
        if (!ok) {
          throw new Error(
            `session key '${key}' failed predicate assertion (actual: ${JSON.stringify(actual)})`,
          );
        }
      } else if (!deepEqual(actual, value)) {
        throw new Error(
          `session key '${key}': expected ${JSON.stringify(value)}, got ${JSON.stringify(actual)}`,
        );
      }
    }
    return this;
  }

  assertSessionHasErrors(
    keys?: string | readonly string[] | Record<string, string | readonly string[]>,
  ): this {
    const errors = this.collectSessionErrors();
    if (keys === undefined) {
      if (Object.keys(errors).length === 0) {
        throw new Error("expected session to have errors, but none were found.");
      }
      return this;
    }
    if (typeof keys === "string") {
      if (!errors[keys] || errors[keys]!.length === 0) {
        throw new Error(
          `expected session to have error for '${keys}', found errors: ${JSON.stringify(errors)}`,
        );
      }
      return this;
    }
    if (Array.isArray(keys)) {
      for (const k of keys) {
        if (!errors[k] || errors[k]!.length === 0) {
          throw new Error(
            `expected session to have error for '${k}', found errors: ${JSON.stringify(errors)}`,
          );
        }
      }
      return this;
    }
    for (const [field, expectedMsg] of Object.entries(keys)) {
      const msgs = errors[field];
      if (!msgs || msgs.length === 0) {
        throw new Error(
          `expected session to have error for '${field}', found errors: ${JSON.stringify(errors)}`,
        );
      }
      const expectedList = Array.isArray(expectedMsg) ? expectedMsg : [expectedMsg];
      for (const needle of expectedList) {
        if (!msgs.some((m) => m.includes(needle))) {
          throw new Error(
            `expected session error for '${field}' to contain ${JSON.stringify(needle)}, got ${JSON.stringify(msgs)}`,
          );
        }
      }
    }
    return this;
  }

  assertSessionHasNoErrors(): this {
    const errors = this.collectSessionErrors();
    if (Object.keys(errors).length > 0) {
      throw new Error(
        `expected session to have no errors, but found: ${JSON.stringify(errors)}`,
      );
    }
    return this;
  }

  assertJsonPath(dotPath: string, expected: unknown): this {
    const cur = resolveJsonPath(this.json(), dotPath);
    if (!deepEqual(cur, expected)) {
      throw new Error(
        `JSON path '${dotPath}': expected ${JSON.stringify(expected)}, got ${JSON.stringify(cur)}`,
      );
    }
    return this;
  }

  /**
   * Asserts JSON response either via a fluent `AssertableJson` callback (strict key enforcement
   * unless `.etc()` is called) or recursive subset matching for plain expected values.
   */
  assertJson(expectedOrCallback: ((json: AssertableJson) => void)): this;
  assertJson(expectedOrCallback: Record<string, unknown> | unknown[] | unknown): this;
  assertJson(
    expectedOrCallback:
      | Record<string, unknown>
      | unknown[]
      | unknown
      | ((json: AssertableJson) => void),
  ): this {
    const actual = this.json();
    if (typeof expectedOrCallback === "function") {
      const assertable = new AssertableJson(actual);
      (expectedOrCallback as (json: AssertableJson) => void)(assertable);
      assertable.interacted();
      return this;
    }
    assertJsonSubset(actual, expectedOrCallback, "$");
    return this;
  }

  assertExactJson(expected: unknown): this {
    const actual = this.json();
    if (!deepEqual(actual, expected)) {
      throw new Error(
        `exact JSON mismatch:\nexpected: ${JSON.stringify(expected)}\nactual:   ${JSON.stringify(actual)}`,
      );
    }
    return this;
  }

  assertJsonFragment(fragment: Record<string, unknown>): this {
    const actual = this.json();
    if (!containsJsonFragment(actual, fragment)) {
      throw new Error(
        `expected JSON to contain fragment ${JSON.stringify(fragment)}\nactual: ${JSON.stringify(actual)}`,
      );
    }
    return this;
  }

  assertJsonMissing(fragment: Record<string, unknown>): this {
    const actual = this.json();
    if (containsJsonFragment(actual, fragment)) {
      throw new Error(
        `expected JSON NOT to contain fragment ${JSON.stringify(fragment)}\nactual: ${JSON.stringify(actual)}`,
      );
    }
    return this;
  }

  assertJsonStructure(structure: JsonStructure): this {
    const actual = this.json();
    validateJsonStructure(actual, structure, "$");
    return this;
  }

  assertJsonValidationErrors(
    fields: string | readonly string[] | Record<string, string | readonly string[]>,
    errorKey = "errors",
  ): this {
    const root = this.json();
    if (root === null || typeof root !== "object" || Array.isArray(root)) {
      throw new Error(`expected JSON object with '${errorKey}', got ${JSON.stringify(root)}`);
    }
    const errors = (root as Record<string, unknown>)[errorKey];
    if (errors === null || typeof errors !== "object" || Array.isArray(errors)) {
      throw new Error(
        `expected JSON validation errors under '${errorKey}', got ${JSON.stringify(errors)}`,
      );
    }
    const errMap = errors as Record<string, unknown>;
    if (typeof fields === "string") {
      assertHasFieldError(errMap, fields);
      return this;
    }
    if (Array.isArray(fields)) {
      for (const f of fields) {
        assertHasFieldError(errMap, f);
      }
      return this;
    }
    for (const [field, expectedMsgs] of Object.entries(fields)) {
      const actualMsgs = assertHasFieldError(errMap, field);
      const expectedList = Array.isArray(expectedMsgs) ? expectedMsgs : [expectedMsgs];
      for (const needle of expectedList) {
        if (!actualMsgs.some((m) => m.includes(needle))) {
          throw new Error(
            `validation error for '${field}': expected message containing ${JSON.stringify(needle)}, got ${JSON.stringify(actualMsgs)}`,
          );
        }
      }
    }
    return this;
  }

  assertJsonMissingValidationErrors(
    fields?: string | readonly string[],
    errorKey = "errors",
  ): this {
    const root = this.json();
    if (root === null || typeof root !== "object" || Array.isArray(root)) {
      return this;
    }
    const errors = (root as Record<string, unknown>)[errorKey];
    if (errors === undefined || errors === null) return this;
    if (typeof errors !== "object" || Array.isArray(errors)) return this;
    const errMap = errors as Record<string, unknown>;
    if (fields === undefined) {
      const keys = Object.keys(errMap);
      if (keys.length > 0) {
        throw new Error(
          `expected no JSON validation errors under '${errorKey}', found keys: [${keys.join(", ")}]`,
        );
      }
      return this;
    }
    const list = typeof fields === "string" ? [fields] : fields;
    for (const f of list) {
      if (Object.prototype.hasOwnProperty.call(errMap, f)) {
        throw new Error(
          `expected no JSON validation error for '${f}', found: ${JSON.stringify(errMap[f])}`,
        );
      }
    }
    return this;
  }

  /** Asserts the item/key count of the root JSON value or a nested dot-path value. */
  assertJsonCount(expected: number, path?: string): this {
    const root = this.json();
    const target = path !== undefined ? resolveJsonPath(root, path) : root;
    const label = path !== undefined ? `JSON path '${path}'` : "JSON root";
    if (Array.isArray(target)) {
      if (target.length !== expected) {
        throw new Error(`${label}: expected count ${expected}, got ${target.length}`);
      }
      return this;
    }
    if (target !== null && typeof target === "object") {
      const count = Object.keys(target).length;
      if (count !== expected) {
        throw new Error(`${label}: expected count ${expected}, got ${count}`);
      }
      return this;
    }
    throw new Error(`${label}: expected array or object to count, got ${typeof target}`);
  }

  /**
   * Asserts that the response is an Inertia page (either `X-Inertia: true` JSON or initial HTML
   * shell with `data-page`), optionally verifying its `component` and inspecting its `props`.
   */
  assertInertia(
    component?: string,
    assertProps?: (props: Record<string, unknown>, page: Record<string, unknown>) => void,
  ): this {
    const page = extractInertiaPage(this);
    if (component !== undefined && page["component"] !== component) {
      throw new Error(
        `expected Inertia component '${component}', got '${String(page["component"])}'`,
      );
    }
    if (assertProps) {
      const props = page["props"];
      if (props === null || typeof props !== "object" || Array.isArray(props)) {
        throw new Error("Inertia page is missing a 'props' object");
      }
      assertProps(props as Record<string, unknown>, page);
    }
    return this;
  }

  private requireSessionSnapshot(): SessionSnapshot {
    if (!this.sessionSnapshot) {
      throw new Error(
        "No active session was captured for this response. Did you mount startSession middleware?",
      );
    }
    return this.sessionSnapshot;
  }

  private collectSessionErrors(): Record<string, string[]> {
    const snap = this.requireSessionSnapshot();
    const merged: Record<string, string[]> = {};
    const ingest = (raw: unknown): void => {
      if (!raw || typeof raw !== "object" || Array.isArray(raw)) return;
      for (const [k, v] of Object.entries(raw as Record<string, unknown>)) {
        const list = Array.isArray(v)
          ? v.map((item) => String(item))
          : typeof v === "string"
            ? [v]
            : [];
        if (list.length > 0) {
          merged[k] = merged[k] ? [...merged[k]!, ...list] : list;
        }
      }
    };
    const ingestBags = (rawBags: unknown): void => {
      if (!rawBags || typeof rawBags !== "object" || Array.isArray(rawBags)) return;
      for (const bagVal of Object.values(rawBags as Record<string, unknown>)) {
        ingest(bagVal);
      }
    };

    for (const source of [snap.incomingFlash, snap.values, snap.flash]) {
      ingest(source["errors"]);
      ingestBags(source["_error_bags"]);
    }
    return merged;
  }
}

interface TestClientState {
  readonly cookies: Map<string, string>;
  readonly extraCookies: Record<string, string>;
  readonly extraHeaders: Record<string, string>;
  readonly remoteIp: string;
  readonly principal?: unknown;
  readonly sessionSeed?: Record<string, unknown>;
  readonly followRedirectsMaxHops?: number;
  readonly withoutMiddleware?: boolean | readonly string[];
  readonly withoutExceptionHandling?: boolean;
}

export class TestClient {
  private readonly state: TestClientState;

  private constructor(
    private readonly app: Application,
    state: TestClientState,
  ) {
    this.state = state;
  }

  static of(app: Application): TestClient {
    return new TestClient(app, {
      cookies: new Map(),
      extraCookies: {},
      extraHeaders: {},
      remoteIp: "127.0.0.1",
    });
  }

  private clone(patch: Partial<TestClientState>): TestClient {
    return new TestClient(this.app, { ...this.state, ...patch });
  }

  /** Creates a completely fresh browser client with an empty cookie jar and default state. */
  newBrowser(): TestClient {
    return TestClient.of(this.app);
  }

  actingAs(principal: unknown): TestClient {
    return this.clone({ principal });
  }

  followingRedirects(maxHops = 10): TestClient {
    return this.clone({ followRedirectsMaxHops: Math.max(0, Math.floor(maxHops)) });
  }

  withSession(data: Record<string, unknown>): TestClient {
    return this.clone({
      sessionSeed: { ...(this.state.sessionSeed ?? {}), ...data },
    });
  }

  withCookie(name: string, value: string): TestClient {
    return this.clone({
      extraCookies: { ...this.state.extraCookies, [name]: value },
    });
  }

  from(url: string): TestClient {
    return this.withHeader("Referer", url);
  }

  withHeader(name: string, value: string): TestClient {
    return this.clone({
      extraHeaders: { ...this.state.extraHeaders, [name]: value },
    });
  }

  withHeaders(headers: Record<string, string>): TestClient {
    return this.clone({
      extraHeaders: { ...this.state.extraHeaders, ...headers },
    });
  }

  withIp(ip: string): TestClient {
    return this.clone({ remoteIp: ip });
  }

  withToken(token: string, type = "Bearer"): TestClient {
    return this.withHeader("Authorization", `${type} ${token}`);
  }

  withBasicAuth(user: string, pass: string): TestClient {
    const encoded = Buffer.from(`${user}:${pass}`, "utf8").toString("base64");
    return this.withHeader("Authorization", `Basic ${encoded}`);
  }

  /** Bypasses all middleware (when called with no arguments) or the specified named/grouped middleware. */
  withoutMiddleware(...names: string[]): TestClient {
    if (names.length === 0) {
      return this.clone({ withoutMiddleware: true });
    }
    const existing = this.state.withoutMiddleware;
    if (existing === true) {
      return this;
    }
    const merged = new Set<string>(Array.isArray(existing) ? existing : []);
    for (const name of names) merged.add(name);
    return this.clone({ withoutMiddleware: [...merged] });
  }

  /** Re-enables all middleware previously bypassed via `withoutMiddleware()`. */
  withMiddleware(): TestClient {
    return this.clone({ withoutMiddleware: undefined });
  }

  /** Re-throws unhandled exceptions directly during test requests instead of rendering error responses. */
  withoutExceptionHandling(): TestClient {
    return this.clone({ withoutExceptionHandling: true });
  }

  /** Re-enables normal HTTP exception handling after `withoutExceptionHandling()`. */
  withExceptionHandling(): TestClient {
    return this.clone({ withoutExceptionHandling: false });
  }

  get(target: string): Promise<TestResponse> {
    return this.send("GET", target);
  }

  head(target: string): Promise<TestResponse> {
    return this.send("HEAD", target);
  }

  options(target: string): Promise<TestResponse> {
    return this.send("OPTIONS", target);
  }

  post(target: string, body = ""): Promise<TestResponse> {
    return this.send("POST", target, UTF8_ENCODER.encode(body));
  }

  postForm(
    target: string,
    fields: Record<string, string | number | boolean>,
  ): Promise<TestResponse> {
    return this.sendForm("POST", target, fields);
  }

  postMultipart(
    path: string,
    fields: Record<string, string | number | boolean | readonly string[]> = {},
    files:
      | Record<string, UploadedFile | readonly UploadedFile[]>
      | readonly UploadedFile[] = {},
  ): Promise<TestResponse> {
    const { contentType, body } = encodeMultipartFormData(fields, files);
    return this.withHeader("Content-Type", contentType).send("POST", path, body);
  }

  putForm(
    target: string,
    fields: Record<string, string | number | boolean>,
  ): Promise<TestResponse> {
    return this.sendForm("PUT", target, fields);
  }

  patchForm(
    target: string,
    fields: Record<string, string | number | boolean>,
  ): Promise<TestResponse> {
    return this.sendForm("PATCH", target, fields);
  }

  private sendForm(
    method: HttpMethod,
    target: string,
    fields: Record<string, string | number | boolean>,
  ): Promise<TestResponse> {
    const sp = new URLSearchParams();
    for (const [k, v] of Object.entries(fields)) {
      sp.append(k, String(v));
    }
    return this.withHeader("Content-Type", "application/x-www-form-urlencoded").send(
      method,
      target,
      UTF8_ENCODER.encode(sp.toString()),
    );
  }

  put(target: string, body = ""): Promise<TestResponse> {
    return this.send("PUT", target, UTF8_ENCODER.encode(body));
  }

  patch(target: string, body = ""): Promise<TestResponse> {
    return this.send("PATCH", target, UTF8_ENCODER.encode(body));
  }

  getJson(target: string): Promise<TestResponse> {
    return this.withHeader("Accept", "application/json").get(target);
  }

  postJson(target: string, payload: unknown): Promise<TestResponse> {
    return this.withHeaders({
      Accept: "application/json",
      "Content-Type": "application/json",
    }).send("POST", target, UTF8_ENCODER.encode(JSON.stringify(payload)));
  }

  putJson(target: string, payload: unknown): Promise<TestResponse> {
    return this.withHeaders({
      Accept: "application/json",
      "Content-Type": "application/json",
    }).send("PUT", target, UTF8_ENCODER.encode(JSON.stringify(payload)));
  }

  patchJson(target: string, payload: unknown): Promise<TestResponse> {
    return this.withHeaders({
      Accept: "application/json",
      "Content-Type": "application/json",
    }).send("PATCH", target, UTF8_ENCODER.encode(JSON.stringify(payload)));
  }

  delete(target: string): Promise<TestResponse> {
    return this.send("DELETE", target);
  }

  deleteJson(target: string): Promise<TestResponse> {
    return this.withHeader("Accept", "application/json").send("DELETE", target);
  }

  async send(method: HttpMethod, target: string, body?: Uint8Array): Promise<TestResponse> {
    let curMethod = method;
    let curTarget = target;
    let curBody = body;
    let curHeaders: Record<string, string> = { ...this.state.extraHeaders };
    let seedSession = this.state.sessionSeed;
    const maxHops = this.state.followRedirectsMaxHops ?? 0;

    let hops = 0;
    while (true) {
      const res = await this.dispatchOnce(curMethod, curTarget, curHeaders, curBody, seedSession);
      seedSession = undefined; // Only apply initial session seed on the first hop

      const location = res.header("location");
      const isRedirect =
        (res.status === 301 ||
          res.status === 302 ||
          res.status === 303 ||
          res.status === 307 ||
          res.status === 308) &&
        location !== undefined;

      if (!isRedirect || this.state.followRedirectsMaxHops === undefined) {
        return res;
      }

      if (hops >= maxHops) {
        throw new Error(`Exceeded maximum redirects (${maxHops}) while requesting '${target}'.`);
      }
      hops++;

      curTarget = resolveRedirectTarget(curTarget, location);
      if (res.status === 301 || res.status === 302 || res.status === 303) {
        curMethod = "GET";
        curBody = undefined;
        const nextHeaders: Record<string, string> = {};
        for (const [k, v] of Object.entries(curHeaders)) {
          if (k.toLowerCase() !== "content-type") {
            nextHeaders[k] = v;
          }
        }
        curHeaders = nextHeaders;
      }
    }
  }

  private async dispatchOnce(
    method: HttpMethod,
    target: string,
    extraHeaders: Record<string, string>,
    body?: Uint8Array,
    sessionSeed?: Record<string, unknown>,
  ): Promise<TestResponse> {
    const headers: Record<string, string> = { ...extraHeaders };
    const mergedCookies = new Map<string, string>(this.state.cookies);
    for (const [k, v] of Object.entries(this.state.extraCookies)) {
      mergedCookies.set(k, v);
    }
    if (mergedCookies.size > 0 && !headers["Cookie"] && !headers["cookie"]) {
      headers["Cookie"] = [...mergedCookies.entries()].map(([k, v]) => `${k}=${v}`).join("; ");
    }

    const req = new TarvaRequest({
      method,
      target,
      headers,
      body,
      remoteAddress: this.state.remoteIp,
    });

    const attributes = new Map<string, unknown>();
    if (this.state.principal !== undefined) {
      attributes.set(PRINCIPAL_ATTR, this.state.principal);
    }
    if (sessionSeed !== undefined) {
      attributes.set(SESSION_SEED_ATTR, { ...sessionSeed });
    }

    let capturedSession: SessionSnapshot | undefined;
    const res = await this.app.handle(req, {
      attributes,
      withoutMiddleware: this.state.withoutMiddleware,
      withoutExceptionHandling: this.state.withoutExceptionHandling,
      onComplete: (attrs) => {
        const sessionObj = attrs.get(SESSION_ATTR) as SessionLike | undefined;
        if (sessionObj && typeof sessionObj._serialize === "function") {
          const ser = sessionObj._serialize();
          const incomingFlash =
            typeof sessionObj._incomingFlash === "function"
              ? sessionObj._incomingFlash()
              : {};
          capturedSession = {
            values: structuredClone(ser.values),
            flash: structuredClone(ser.flash),
            incomingFlash: structuredClone(incomingFlash),
          };
        }
      },
    });
    const rawBytes = await res.bodyBytes();

    // Update cookie jar from Set-Cookie headers
    for (const sc of res.headersAll("set-cookie")) {
      const first = sc.split(";")[0] ?? "";
      const eq = first.indexOf("=");
      if (eq > 0) {
        const name = first.slice(0, eq).trim();
        const val = first.slice(eq + 1).trim();
        if (sc.includes("Max-Age=0") || val === "") {
          this.state.cookies.delete(name);
        } else {
          this.state.cookies.set(name, val);
        }
      }
    }
    return new TestResponse(res, rawBytes, capturedSession);
  }
}

function lookupSessionKey(
  source: Record<string, unknown>,
  key: string,
): { readonly found: boolean; readonly value: unknown } {
  if (Object.prototype.hasOwnProperty.call(source, key)) {
    return { found: true, value: source[key] };
  }
  if (!key.includes(".")) {
    return { found: false, value: undefined };
  }
  let cur: unknown = source;
  for (const part of key.split(".")) {
    if (
      cur === null ||
      typeof cur !== "object" ||
      Array.isArray(cur) ||
      !Object.prototype.hasOwnProperty.call(cur, part)
    ) {
      return { found: false, value: undefined };
    }
    cur = (cur as Record<string, unknown>)[part];
  }
  return { found: true, value: cur };
}

function resolveRedirectTarget(currentTarget: string, location: string): string {
  if (/^https?:\/\//i.test(location)) {
    const parsed = new URL(location);
    return `${parsed.pathname}${parsed.search}`;
  }
  const base = new URL(currentTarget.startsWith("/") ? currentTarget : `/${currentTarget}`, "http://tarva.local");
  const next = new URL(location, base);
  return `${next.pathname}${next.search}`;
}

function parseSetCookies(
  headers: readonly string[],
): Map<string, { value: string; expired: boolean }> {
  const map = new Map<string, { value: string; expired: boolean }>();
  for (const sc of headers) {
    const parts = sc.split(";").map((p) => p.trim());
    const first = parts[0] ?? "";
    const eq = first.indexOf("=");
    if (eq <= 0) continue;
    const name = first.slice(0, eq).trim();
    const value = first.slice(eq + 1).trim();
    const lowerAttrs = parts.slice(1).map((p) => p.toLowerCase());
    const expired =
      lowerAttrs.some((a) => a === "max-age=0" || a.startsWith("max-age=-")) || value === "";
    map.set(name, { value, expired });
  }
  return map;
}

function resolveJsonPath(root: unknown, dotPath: string): unknown {
  let cur: unknown = root;
  for (const seg of dotPath.split(".")) {
    if (cur === null || cur === undefined || typeof cur !== "object") {
      throw new Error(`JSON path '${dotPath}' missing at '${seg}'`);
    }
    cur = (cur as Record<string, unknown>)[seg];
  }
  return cur;
}

function assertJsonSubset(actual: unknown, expected: unknown, path: string): void {
  if (expected === null || typeof expected !== "object") {
    if (actual !== expected) {
      throw new Error(
        `JSON mismatch at ${path}: expected ${JSON.stringify(expected)}, got ${JSON.stringify(actual)}`,
      );
    }
    return;
  }
  if (Array.isArray(expected)) {
    if (!Array.isArray(actual)) {
      throw new Error(
        `JSON mismatch at ${path}: expected array, got ${JSON.stringify(actual)}`,
      );
    }
    if (actual.length !== expected.length) {
      throw new Error(
        `JSON mismatch at ${path}: expected array of length ${expected.length}, got ${actual.length}`,
      );
    }
    for (let i = 0; i < expected.length; i++) {
      assertJsonSubset(actual[i], expected[i], `${path}[${i}]`);
    }
    return;
  }
  if (actual === null || typeof actual !== "object" || Array.isArray(actual)) {
    throw new Error(
      `JSON mismatch at ${path}: expected object, got ${JSON.stringify(actual)}`,
    );
  }
  const actualObj = actual as Record<string, unknown>;
  for (const [key, val] of Object.entries(expected as Record<string, unknown>)) {
    if (!(key in actualObj)) {
      throw new Error(
        `JSON mismatch at ${path}.${key}: missing expected key '${key}' in ${JSON.stringify(actualObj)}`,
      );
    }
    assertJsonSubset(actualObj[key], val, `${path}.${key}`);
  }
}

function matchesSubset(actual: unknown, expected: unknown): boolean {
  if (expected === null || typeof expected !== "object") {
    return Object.is(actual, expected);
  }
  if (Array.isArray(expected)) {
    if (!Array.isArray(actual) || actual.length !== expected.length) return false;
    return expected.every((el, i) => matchesSubset(actual[i], el));
  }
  if (actual === null || typeof actual !== "object" || Array.isArray(actual)) {
    return false;
  }
  const actualObj = actual as Record<string, unknown>;
  for (const [k, v] of Object.entries(expected as Record<string, unknown>)) {
    if (!Object.prototype.hasOwnProperty.call(actualObj, k)) return false;
    if (!matchesSubset(actualObj[k], v)) return false;
  }
  return true;
}

function containsJsonFragment(node: unknown, fragment: Record<string, unknown>): boolean {
  if (node === null || typeof node !== "object") return false;
  if (!Array.isArray(node) && matchesSubset(node, fragment)) return true;
  if (Array.isArray(node)) {
    return node.some((el) => containsJsonFragment(el, fragment));
  }
  for (const val of Object.values(node as Record<string, unknown>)) {
    if (containsJsonFragment(val, fragment)) return true;
  }
  return false;
}

function validateJsonStructure(actual: unknown, structure: JsonStructure, path: string): void {
  if (Array.isArray(structure)) {
    for (const entry of structure) {
      if (typeof entry === "string") {
        if (entry === "*") {
          if (!Array.isArray(actual)) {
            throw new Error(`JSON structure at ${path}: expected array, got ${JSON.stringify(actual)}`);
          }
          continue;
        }
        if (actual === null || typeof actual !== "object" || Array.isArray(actual)) {
          throw new Error(
            `JSON structure at ${path}: expected object containing '${entry}', got ${JSON.stringify(actual)}`,
          );
        }
        if (!Object.prototype.hasOwnProperty.call(actual, entry)) {
          throw new Error(`JSON structure at ${path}: missing required key '${entry}'`);
        }
      } else if (entry && typeof entry === "object") {
        validateJsonStructure(actual, entry, path);
      }
    }
    return;
  }

  for (const [key, sub] of Object.entries(structure)) {
    if (key === "*") {
      if (!Array.isArray(actual)) {
        throw new Error(
          `JSON structure at ${path}: expected array for wildcard '*', got ${JSON.stringify(actual)}`,
        );
      }
      for (let i = 0; i < actual.length; i++) {
        validateJsonStructure(actual[i], sub, `${path}[${i}]`);
      }
      continue;
    }
    if (actual === null || typeof actual !== "object" || Array.isArray(actual)) {
      throw new Error(
        `JSON structure at ${path}: expected object containing '${key}', got ${JSON.stringify(actual)}`,
      );
    }
    const obj = actual as Record<string, unknown>;
    if (!Object.prototype.hasOwnProperty.call(obj, key)) {
      throw new Error(`JSON structure at ${path}: missing required key '${key}'`);
    }
    validateJsonStructure(obj[key], sub, `${path}.${key}`);
  }
}

function assertHasFieldError(errMap: Record<string, unknown>, field: string): string[] {
  if (!Object.prototype.hasOwnProperty.call(errMap, field)) {
    throw new Error(
      `expected JSON validation error for '${field}', found fields: [${Object.keys(errMap).join(", ")}]`,
    );
  }
  const raw = errMap[field];
  const list = Array.isArray(raw)
    ? raw.map((x) => String(x))
    : typeof raw === "string"
      ? [raw]
      : [];
  if (list.length === 0) {
    throw new Error(`expected non-empty validation error messages for '${field}'`);
  }
  return list;
}

function extractInertiaPage(res: TestResponse): Record<string, unknown> {
  let raw: unknown;
  if (res.header("x-inertia")?.toLowerCase() === "true") {
    raw = res.json();
  } else {
    const html = res.text();
    const scriptMatch = /<script\b[^>]*\bdata-page=["'][^"']*["'][^>]*type=["']application\/json["'][^>]*>([\s\S]*?)<\/script>/i.exec(
      html,
    );
    if (scriptMatch?.[1]) {
      raw = JSON.parse(scriptMatch[1]);
    } else {
      const attrMatch = /\bdata-page=(?:"([^"]*)"|'([^']*)')/.exec(html);
      const encoded = attrMatch?.[1] ?? attrMatch?.[2];
      if (!encoded) {
        throw new Error(
          `expected an Inertia response (X-Inertia header or data-page attribute)\nbody: ${html}`,
        );
      }
      raw = JSON.parse(unescapeHtmlAttr(encoded));
    }
  }
  if (
    raw === null ||
    typeof raw !== "object" ||
    Array.isArray(raw) ||
    typeof (raw as Record<string, unknown>)["component"] !== "string"
  ) {
    throw new Error(`invalid Inertia page payload: ${JSON.stringify(raw)}`);
  }
  return raw as Record<string, unknown>;
}

function unescapeHtmlAttr(s: string): string {
  return s
    .replaceAll("&quot;", '"')
    .replaceAll("&#39;", "'")
    .replaceAll("&#x27;", "'")
    .replaceAll("&lt;", "<")
    .replaceAll("&gt;", ">")
    .replaceAll("&amp;", "&");
}
