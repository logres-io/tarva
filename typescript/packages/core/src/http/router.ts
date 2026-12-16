import type { MiddlewareRegistry } from "./middleware.js";
import type { Handler, HttpMethod, Middleware, MiddlewareRef, TarvaRequest, TarvaResponse } from "./types.js";
import { HttpException } from "./types.js";

export interface CompiledRoute {
  readonly methods: readonly HttpMethod[];
  readonly uri: string;
  readonly name?: string;
  readonly middlewareNames: readonly string[];
  readonly handler: Handler;
  readonly regex: RegExp;
  readonly paramNames: readonly string[];
}

export class RouteBuilder {
  private routeName?: string;
  private readonly extraMiddleware: MiddlewareRef[] = [];
  private readonly excludedMiddleware = new Set<string>();
  private readonly constraints = new Map<string, string>();
  private maxBody?: number;

  constructor(
    readonly methods: readonly HttpMethod[],
    readonly uri: string,
    readonly handler: Handler,
    readonly groupMiddleware: readonly MiddlewareRef[],
  ) {}

  name(name: string): this {
    this.routeName = name;
    return this;
  }

  middleware(...mw: MiddlewareRef[]): this {
    this.extraMiddleware.push(...mw);
    return this;
  }

  withoutMiddleware(...names: string[]): this {
    for (const n of names) this.excludedMiddleware.add(n);
    return this;
  }

  where(param: string, pattern: string): this {
    this.constraints.set(param, pattern);
    return this;
  }

  whereNumber(param: string): this {
    return this.where(param, "\\d+");
  }

  whereAlpha(param: string): this {
    return this.where(param, "[A-Za-z]+");
  }

  whereAlphaNumeric(param: string): this {
    return this.where(param, "[A-Za-z0-9]+");
  }

  whereUuid(param: string): this {
    return this.where(
      param,
      "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}",
    );
  }

  whereUlid(param: string): this {
    return this.where(param, "[0-7][0-9A-HJKMNP-TV-Za-hjkmnp-tv-z]{25}");
  }

  whereIn(param: string, values: readonly string[]): this {
    if (values.length === 0) {
      return this.where(param, "(?!.)");
    }
    const escaped = values.map((v) => v.replace(/[.*+?^${}()|[\]\\]/g, "\\$&"));
    return this.where(param, `(?:${escaped.join("|")})`);
  }

  maxBodyBytes(bytes: number): this {
    this.maxBody = bytes;
    return this;
  }

  compile(registry: MiddlewareRegistry): CompiledRoute {
    const paramNames: string[] = [];
    const regexStr = this.uri
      .replace(/[.+?^${}()|[\]\\]/g, (ch) => (ch === "{" || ch === "}" ? ch : `\\${ch}`))
      .replace(/\{([A-Za-z0-9_]+)\}/g, (_match, pName: string) => {
        paramNames.push(pName);
        const constraint = this.constraints.get(pName) ?? "[^/]+";
        return `(${constraint})`;
      });
    const regex = new RegExp(`^${regexStr}$`);
    const allRefs = [...this.groupMiddleware, ...this.extraMiddleware];
    const resolved = registry.resolve(allRefs, this.excludedMiddleware);
    let finalHandler = this.handler;
    if (this.maxBody !== undefined) {
      const limit = this.maxBody;
      const inner = finalHandler;
      finalHandler = (req) => {
        if (req.body.byteLength > limit) throw HttpException.payloadTooLarge();
        return inner(req);
      };
    }
    const composed = composeMiddleware(resolved, finalHandler);
    const mwNames = allRefs.map((m) => (typeof m === "string" ? m : m.name || "inline"));
    return {
      methods: this.methods,
      uri: this.uri,
      name: this.routeName,
      middlewareNames: mwNames,
      handler: composed,
      regex,
      paramNames,
    };
  }
}

export class GroupBuilder {
  private prefixPath = "";
  private readonly groupMiddleware: MiddlewareRef[] = [];

  constructor(private readonly router: Router) {}

  prefix(path: string): this {
    this.prefixPath = joinPaths(this.prefixPath, path);
    return this;
  }

  middleware(...mw: MiddlewareRef[]): this {
    this.groupMiddleware.push(...mw);
    return this;
  }

  group(fn: (r: Router) => void): void {
    this.router.withGroup(this.prefixPath, this.groupMiddleware, fn);
  }
}

export interface RouteMatchFound {
  readonly kind: "found";
  readonly route: CompiledRoute;
  readonly params: Record<string, string>;
}

export interface RouteMatchMethodNotAllowed {
  readonly kind: "method_not_allowed";
  readonly allowed: readonly HttpMethod[];
}

export interface RouteMatchNotFound {
  readonly kind: "not_found";
}

export type RouteMatch = RouteMatchFound | RouteMatchMethodNotAllowed | RouteMatchNotFound;

export class RouteTable {
  private readonly byName = new Map<string, CompiledRoute>();

  constructor(
    private readonly compiled: readonly CompiledRoute[],
    private readonly fallbacks: readonly { prefix: string; handler: Handler }[],
  ) {
    for (const r of compiled) {
      if (r.name) this.byName.set(r.name, r);
    }
  }

  routes(): readonly CompiledRoute[] {
    return this.compiled;
  }

  match(method: HttpMethod, path: string): RouteMatch {
    const allowed = new Set<HttpMethod>();
    for (const route of this.compiled) {
      const m = route.regex.exec(path);
      if (!m) continue;
      if (route.methods.includes(method)) {
        const params: Record<string, string> = {};
        for (let i = 0; i < route.paramNames.length; i++) {
          const key = route.paramNames[i]!;
          const raw = m[i + 1] ?? "";
          try {
            params[key] = decodeURIComponent(raw);
          } catch {
            params[key] = raw;
          }
        }
        return { kind: "found", route, params };
      }
      for (const allowedMethod of route.methods) allowed.add(allowedMethod);
    }
    if (allowed.size > 0) {
      return { kind: "method_not_allowed", allowed: [...allowed] };
    }
    return { kind: "not_found" };
  }

  fallbackFor(method: HttpMethod, path: string): Handler | undefined {
    if (method !== "GET" && method !== "HEAD") return undefined;
    // Deliberate Tarva rule: a root fallback leaves `/api` alone so unknown API routes get JSON 404.
    for (const fb of this.fallbacks) {
      if (fb.prefix === "/") {
        if (path === "/api" || path.startsWith("/api/")) continue;
        return fb.handler;
      }
      if (path === fb.prefix || path.startsWith(`${fb.prefix}/`)) {
        return fb.handler;
      }
    }
    return undefined;
  }

  url(name: string, params: Record<string, string | number> = {}): string {
    const route = this.byName.get(name);
    if (!route) throw new Error(`unknown named route '${name}'`);
    return route.uri.replace(/\{([A-Za-z0-9_]+)\}/g, (_m, key: string) => {
      const val = params[key];
      if (val === undefined) throw new Error(`missing route parameter '${key}' for route '${name}'`);
      return encodeURIComponent(String(val));
    });
  }
}

export class Router {
  private readonly builders: RouteBuilder[] = [];
  private readonly fallbacks: { prefix: string; handler: Handler; middleware: MiddlewareRef[] }[] = [];
  private currentPrefix = "";
  private currentMiddleware: MiddlewareRef[] = [];

  get(uri: string, handler: Handler): RouteBuilder {
    return this.add(["GET", "HEAD"], uri, handler);
  }

  post(uri: string, handler: Handler): RouteBuilder {
    return this.add(["POST"], uri, handler);
  }

  put(uri: string, handler: Handler): RouteBuilder {
    return this.add(["PUT"], uri, handler);
  }

  patch(uri: string, handler: Handler): RouteBuilder {
    return this.add(["PATCH"], uri, handler);
  }

  delete(uri: string, handler: Handler): RouteBuilder {
    return this.add(["DELETE"], uri, handler);
  }

  options(uri: string, handler: Handler): RouteBuilder {
    return this.add(["OPTIONS"], uri, handler);
  }

  any(uri: string, handler: Handler): RouteBuilder {
    return this.add(["GET", "HEAD", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"], uri, handler);
  }

  prefix(path: string): GroupBuilder {
    return new GroupBuilder(this).prefix(path);
  }

  middleware(...mw: MiddlewareRef[]): GroupBuilder {
    return new GroupBuilder(this).middleware(...mw);
  }

  fallback(handler: Handler): void {
    const prefix = this.currentPrefix === "" ? "/" : this.currentPrefix;
    this.fallbacks.push({ prefix, handler, middleware: [...this.currentMiddleware] });
  }

  withGroup(prefix: string, middleware: readonly MiddlewareRef[], fn: (r: Router) => void): void {
    const prevPrefix = this.currentPrefix;
    const prevMw = this.currentMiddleware;
    this.currentPrefix = joinPaths(prevPrefix, prefix);
    this.currentMiddleware = [...prevMw, ...middleware];
    try {
      fn(this);
    } finally {
      this.currentPrefix = prevPrefix;
      this.currentMiddleware = prevMw;
    }
  }

  compile(registry: MiddlewareRegistry): RouteTable {
    const compiled = this.builders.map((b) => b.compile(registry));
    // More specific prefixes win first.
    const sortedFallbacks = [...this.fallbacks]
      .sort((a, b) => b.prefix.length - a.prefix.length)
      .map((fb) => ({
        prefix: fb.prefix,
        handler: composeMiddleware(registry.resolve(fb.middleware), fb.handler),
      }));
    return new RouteTable(compiled, sortedFallbacks);
  }

  private add(methods: readonly HttpMethod[], uri: string, handler: Handler): RouteBuilder {
    const fullUri = joinPaths(this.currentPrefix, uri);
    const builder = new RouteBuilder(methods, fullUri, handler, [...this.currentMiddleware]);
    this.builders.push(builder);
    return builder;
  }
}

export function composeMiddleware(middleware: readonly Middleware[], handler: Handler): Handler {
  let next = handler;
  for (let i = middleware.length - 1; i >= 0; i--) {
    const mw = middleware[i]!;
    const downstream = next;
    next = (req: TarvaRequest): TarvaResponse | Promise<TarvaResponse> => mw(req, downstream);
  }
  return next;
}

function joinPaths(base: string, child: string): string {
  const a = base.replace(/\/+$/, "");
  const b = child.startsWith("/") ? child : `/${child}`;
  const joined = `${a}${b}`.replace(/\/+/g, "/");
  return joined.length > 1 && joined.endsWith("/") ? joined.slice(0, -1) : joined;
}
