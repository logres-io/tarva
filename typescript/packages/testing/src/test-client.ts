import type { Application, HttpMethod, TarvaResponse } from "@tarva/core";
import { TarvaRequest } from "@tarva/core";

const UTF8_ENCODER = new TextEncoder();

export class TestResponse {
  private cachedText?: string;

  constructor(
    readonly response: TarvaResponse,
    private readonly rawBytes: Uint8Array,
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

  assertHeader(name: string, expected: string): this {
    const actual = this.header(name);
    if (actual !== expected) {
      throw new Error(`expected header '${name}' to be '${expected}', got '${actual}'`);
    }
    return this;
  }

  assertJsonPath(dotPath: string, expected: unknown): this {
    const cur = resolveJsonPath(this.json(), dotPath);
    if (JSON.stringify(cur) !== JSON.stringify(expected)) {
      throw new Error(
        `JSON path '${dotPath}': expected ${JSON.stringify(expected)}, got ${JSON.stringify(cur)}`,
      );
    }
    return this;
  }

  /** Asserts that the JSON response contains `expected` (recursive subset match for objects). */
  assertJson(expected: unknown): this {
    const actual = this.json();
    assertJsonSubset(actual, expected, "$");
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
}

export class TestClient {
  private readonly cookies = new Map<string, string>();
  private readonly extraHeaders: Record<string, string>;
  private readonly remoteIp: string;

  private constructor(
    private readonly app: Application,
    cookies: Map<string, string>,
    extraHeaders: Record<string, string>,
    remoteIp: string,
  ) {
    this.cookies = cookies;
    this.extraHeaders = extraHeaders;
    this.remoteIp = remoteIp;
  }

  static of(app: Application): TestClient {
    return new TestClient(app, new Map(), {}, "127.0.0.1");
  }

  withHeader(name: string, value: string): TestClient {
    return new TestClient(this.app, this.cookies, { ...this.extraHeaders, [name]: value }, this.remoteIp);
  }

  withHeaders(headers: Record<string, string>): TestClient {
    return new TestClient(
      this.app,
      this.cookies,
      { ...this.extraHeaders, ...headers },
      this.remoteIp,
    );
  }

  withIp(ip: string): TestClient {
    return new TestClient(this.app, this.cookies, this.extraHeaders, ip);
  }

  withToken(token: string, type = "Bearer"): TestClient {
    return this.withHeader("Authorization", `${type} ${token}`);
  }

  withBasicAuth(user: string, pass: string): TestClient {
    const encoded = Buffer.from(`${user}:${pass}`, "utf8").toString("base64");
    return this.withHeader("Authorization", `Basic ${encoded}`);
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
    const sp = new URLSearchParams();
    for (const [k, v] of Object.entries(fields)) {
      sp.append(k, String(v));
    }
    return this.withHeader("Content-Type", "application/x-www-form-urlencoded").send(
      "POST",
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
    const headers: Record<string, string> = { ...this.extraHeaders };
    if (this.cookies.size > 0 && !headers["Cookie"] && !headers["cookie"]) {
      headers["Cookie"] = [...this.cookies.entries()].map(([k, v]) => `${k}=${v}`).join("; ");
    }
    const req = new TarvaRequest({
      method,
      target,
      headers,
      body,
      remoteAddress: this.remoteIp,
    });
    const res = await this.app.handle(req);
    const rawBytes = await res.bodyBytes();

    // Update cookie jar from Set-Cookie headers
    for (const sc of res.headersAll("set-cookie")) {
      const first = sc.split(";")[0] ?? "";
      const eq = first.indexOf("=");
      if (eq > 0) {
        const name = first.slice(0, eq).trim();
        const val = first.slice(eq + 1).trim();
        if (sc.includes("Max-Age=0") || val === "") {
          this.cookies.delete(name);
        } else {
          this.cookies.set(name, val);
        }
      }
    }
    return new TestResponse(res, rawBytes);
  }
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
