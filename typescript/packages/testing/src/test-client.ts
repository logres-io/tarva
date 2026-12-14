import type { Application, HttpMethod, SeroniResponse } from "@seroni/core";
import { SeroniRequest } from "@seroni/core";

const UTF8_ENCODER = new TextEncoder();

export class TestResponse {
  private cachedText?: string;

  constructor(
    readonly response: SeroniResponse,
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

  assertNotFound(): this {
    return this.assertStatus(404);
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
    let cur: unknown = this.json();
    for (const seg of dotPath.split(".")) {
      if (cur === null || cur === undefined || typeof cur !== "object") {
        throw new Error(`JSON path '${dotPath}' missing at '${seg}'`);
      }
      cur = (cur as Record<string, unknown>)[seg];
    }
    if (JSON.stringify(cur) !== JSON.stringify(expected)) {
      throw new Error(
        `JSON path '${dotPath}': expected ${JSON.stringify(expected)}, got ${JSON.stringify(cur)}`,
      );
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

  get(target: string): Promise<TestResponse> {
    return this.send("GET", target);
  }

  options(target: string): Promise<TestResponse> {
    return this.send("OPTIONS", target);
  }

  post(target: string, body = ""): Promise<TestResponse> {
    return this.send("POST", target, UTF8_ENCODER.encode(body));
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
    const req = new SeroniRequest({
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
