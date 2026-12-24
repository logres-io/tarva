import { Current, SCOPE } from "../scope.js";
import type { MiddlewareRegistry, ResolvedMiddlewareEntry } from "./middleware.js";
import type {
  Handler,
  HttpMethod,
  Middleware,
  MiddlewareRef,
  TarvaRequest,
} from "./types.js";
import { HttpException, isTerminableMiddleware, TarvaResponse } from "./types.js";

export type ResourceAction =
  | "index"
  | "create"
  | "store"
  | "show"
  | "edit"
  | "update"
  | "destroy";

export type ApiResourceAction = "index" | "store" | "show" | "update" | "destroy";

export interface ResourceController {
  index?: Handler;
  create?: Handler;
  store?: Handler;
  show?: Handler;
  edit?: Handler;
  update?: Handler;
  destroy?: Handler;
}

export interface ResourceOptions {
  readonly only?: readonly ResourceAction[];
  readonly except?: readonly ResourceAction[];
  readonly param?: string;
  readonly names?: Partial<Record<ResourceAction, string>>;
  readonly middleware?: readonly MiddlewareRef[];
}

export type SingletonAction = "show" | "create" | "store" | "edit" | "update" | "destroy";

export interface SingletonController {
  show?: Handler;
  create?: Handler;
  store?: Handler;
  edit?: Handler;
  update?: Handler;
  destroy?: Handler;
}

export interface SingletonOptions {
  readonly creatable?: boolean;
  readonly destroyable?: boolean;
  readonly only?: readonly SingletonAction[];
  readonly except?: readonly SingletonAction[];
  readonly middleware?: readonly MiddlewareRef[];
  readonly name?: string;
  readonly names?: Partial<Record<SingletonAction, string>>;
}

export type ViewRenderer =
  | string
  | ((
      data: Record<string, unknown>,
      req: TarvaRequest,
    ) => string | TarvaResponse | Promise<string | TarvaResponse>);

export interface InertiaPagePayload {
  readonly component: string;
  readonly props: Record<string, unknown>;
  readonly url: string;
  readonly version: string;
}

export type InertiaPropsInput =
  | Record<string, unknown>
  | ((req: TarvaRequest) => Record<string, unknown> | Promise<Record<string, unknown>>);

const INERTIA_SHARED_PROPS_ATTR = "tarva.inertia.shared";
const INERTIA_VERSION_ATTR = "tarva.inertia.version";
const INERTIA_ROOT_TEMPLATE_ATTR = "tarva.inertia.root";

function escapeHtmlBasic(s: string): string {
  return s
    .replaceAll("&", "&amp;")
    .replaceAll("<", "&lt;")
    .replaceAll(">", "&gt;")
    .replaceAll('"', "&quot;")
    .replaceAll("'", "&#39;");
}

/**
 * The markup the Inertia client starts from, for a root template's `<body>`: the page as JSON in a
 * `<script data-page>` element, and the empty element the app mounts on. Inertia 3 clients read the
 * page from nowhere else.
 */
export function inertiaMount(page: unknown, id = "app"): string {
  const json = JSON.stringify(page).replace(
    /[<>&\u2028\u2029]/g,
    (c) => `\\u${c.charCodeAt(0).toString(16).padStart(4, "0")}`,
  );
  return `<script data-page="${id}" type="application/json">${json}</script><div id="${id}"></div>`;
}

function defaultInertiaRootHtml(page: InertiaPagePayload): string {
  return `<!doctype html>
<html lang="en">
<head><meta charset="utf-8" /><meta name="viewport" content="width=device-width,initial-scale=1" /></head>
<body>${inertiaMount(page)}</body>
</html>`;
}

/**
 * Lightweight Inertia response helper with zero dependency on `@tarvajs/ui`.
 * Automatically cooperates with `inertiaMiddleware` shared props, version, and root template
 * when mounted, and returns either an `X-Inertia: true` JSON page or an HTML `data-page` shell.
 */
export async function inertiaResponse(
  req: TarvaRequest,
  component: string,
  props: InertiaPropsInput = {},
): Promise<TarvaResponse> {
  const shared =
    Current.requestAttribute<Record<string, unknown>>(INERTIA_SHARED_PROPS_ATTR) ?? {};
  const version = Current.requestAttribute<string>(INERTIA_VERSION_ATTR) ?? "1";
  const rootTemplate =
    Current.requestAttribute<(page: InertiaPagePayload) => string>(INERTIA_ROOT_TEMPLATE_ATTR) ??
    defaultInertiaRootHtml;

  const ownProps = typeof props === "function" ? await props(req) : props;
  const mergedRaw: Record<string, unknown> = { ...shared, ...ownProps };
  const resolvedProps: Record<string, unknown> = {};
  for (const [k, v] of Object.entries(mergedRaw)) {
    resolvedProps[k] = typeof v === "function" ? await (v as () => unknown)() : v;
  }

  const page: InertiaPagePayload = {
    component,
    props: resolvedProps,
    url: req.rawQuery !== undefined ? `${req.path}?${req.rawQuery}` : req.path,
    version,
  };

  if (req.header("x-inertia")?.toLowerCase() === "true") {
    return TarvaResponse.json(page)
      .withHeader("X-Inertia", "true")
      .withHeader("Vary", "X-Inertia");
  }
  return TarvaResponse.html(rootTemplate(page)).withHeader("Vary", "X-Inertia");
}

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
    const resolved = registry.resolveEntries(allRefs, this.excludedMiddleware);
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

  redirect(from: string, to: string, status = 302): RouteBuilder {
    return this.any(from, () => TarvaResponse.redirect(to, status));
  }

  permanentRedirect(from: string, to: string): RouteBuilder {
    return this.redirect(from, to, 301);
  }

  resource(
    name: string,
    controller: ResourceController,
    opts: ResourceOptions = {},
  ): RouteBuilder[] {
    const clean = name.replace(/^\/+|\/+$/g, "");
    const segments = clean.split(".").filter(Boolean);
    const leaf = segments[segments.length - 1] ?? clean;
    const param = opts.param ?? singularizeParam(leaf);

    let basePath: string;
    if (segments.length > 1) {
      const parts: string[] = [];
      for (let i = 0; i < segments.length - 1; i++) {
        const seg = segments[i]!;
        parts.push(seg, `{${singularizeParam(seg)}}`);
      }
      parts.push(leaf);
      basePath = `/${parts.join("/")}`;
    } else {
      basePath = `/${clean}`;
    }

    const namePrefix = clean.replace(/\//g, ".");
    const onlySet = opts.only ? new Set<ResourceAction>(opts.only) : undefined;
    const exceptSet = opts.except ? new Set<ResourceAction>(opts.except) : undefined;
    const allowed = (action: ResourceAction): boolean => {
      if (onlySet && !onlySet.has(action)) return false;
      if (exceptSet && exceptSet.has(action)) return false;
      return typeof controller[action] === "function";
    };

    const specs: ReadonlyArray<{
      readonly action: ResourceAction;
      readonly methods: readonly HttpMethod[];
      readonly uri: string;
    }> = [
      { action: "index", methods: ["GET", "HEAD"], uri: basePath },
      { action: "create", methods: ["GET", "HEAD"], uri: `${basePath}/create` },
      { action: "store", methods: ["POST"], uri: basePath },
      { action: "show", methods: ["GET", "HEAD"], uri: `${basePath}/{${param}}` },
      { action: "edit", methods: ["GET", "HEAD"], uri: `${basePath}/{${param}}/edit` },
      { action: "update", methods: ["PUT", "PATCH"], uri: `${basePath}/{${param}}` },
      { action: "destroy", methods: ["DELETE"], uri: `${basePath}/{${param}}` },
    ];

    const registered: RouteBuilder[] = [];
    for (const spec of specs) {
      if (!allowed(spec.action)) continue;
      const handler = controller[spec.action]!;
      const routeName = opts.names?.[spec.action] ?? `${namePrefix}.${spec.action}`;
      const rb = this.add(spec.methods, spec.uri, handler).name(routeName);
      if (opts.middleware && opts.middleware.length > 0) {
        rb.middleware(...opts.middleware);
      }
      registered.push(rb);
    }
    return registered;
  }

  apiResource(
    name: string,
    controller: ResourceController,
    opts: ResourceOptions = {},
  ): RouteBuilder[] {
    const except: ResourceAction[] = [...(opts.except ?? []), "create", "edit"];
    return this.resource(name, controller, { ...opts, except });
  }

  singleton(
    path: string,
    controller: SingletonController,
    opts: SingletonOptions = {},
  ): RouteBuilder[] {
    const clean = path.replace(/^\/+|\/+$/g, "");
    let basePath: string;
    if (!clean.includes("/") && !clean.includes("{") && clean.includes(".")) {
      const segments = clean.split(".").filter(Boolean);
      const leaf = segments[segments.length - 1] ?? clean;
      const parts: string[] = [];
      for (let i = 0; i < segments.length - 1; i++) {
        const seg = segments[i]!;
        parts.push(seg, `{${singularizeParam(seg)}}`);
      }
      parts.push(leaf);
      basePath = `/${parts.join("/")}`;
    } else {
      basePath = `/${clean}`;
    }

    const defaultNamePrefix = clean
      .replace(/\{[^}]+\}/g, "")
      .replace(/\//g, ".")
      .replace(/\.+/g, ".")
      .replace(/^\.|\.$/g, "");
    const namePrefix = opts.name ?? defaultNamePrefix;
    const onlySet = opts.only ? new Set<SingletonAction>(opts.only) : undefined;
    const exceptSet = opts.except ? new Set<SingletonAction>(opts.except) : undefined;

    const allowed = (action: SingletonAction): boolean => {
      if (exceptSet?.has(action)) return false;
      if (onlySet && !onlySet.has(action)) return false;
      if ((action === "create" || action === "store") && !opts.creatable && !onlySet?.has(action)) {
        return false;
      }
      if (action === "destroy" && !opts.destroyable && !onlySet?.has(action)) {
        return false;
      }
      return typeof controller[action] === "function";
    };

    const specs: ReadonlyArray<{
      readonly action: SingletonAction;
      readonly methods: readonly HttpMethod[];
      readonly uri: string;
    }> = [
      { action: "create", methods: ["GET", "HEAD"], uri: `${basePath}/create` },
      { action: "store", methods: ["POST"], uri: basePath },
      { action: "show", methods: ["GET", "HEAD"], uri: basePath },
      { action: "edit", methods: ["GET", "HEAD"], uri: `${basePath}/edit` },
      { action: "update", methods: ["PUT", "PATCH"], uri: basePath },
      { action: "destroy", methods: ["DELETE"], uri: basePath },
    ];

    const registered: RouteBuilder[] = [];
    for (const spec of specs) {
      if (!allowed(spec.action)) continue;
      const handler = controller[spec.action]!;
      const routeName =
        opts.names?.[spec.action] ?? (namePrefix ? `${namePrefix}.${spec.action}` : spec.action);
      const rb = this.add(spec.methods, spec.uri, handler).name(routeName);
      if (opts.middleware && opts.middleware.length > 0) {
        rb.middleware(...opts.middleware);
      }
      registered.push(rb);
    }
    return registered;
  }

  apiSingleton(
    path: string,
    controller: SingletonController,
    opts: SingletonOptions = {},
  ): RouteBuilder[] {
    const except: SingletonAction[] = [...(opts.except ?? []), "create", "edit"];
    return this.singleton(path, controller, { ...opts, except });
  }

  view(
    path: string,
    templateOrRenderer: ViewRenderer,
    data: Record<string, unknown> = {},
  ): RouteBuilder {
    return this.get(path, async (req) => {
      if (typeof templateOrRenderer === "function") {
        const rendered = await templateOrRenderer({ ...data }, req);
        return typeof rendered === "string" ? TarvaResponse.html(rendered) : rendered;
      }
      const html = interpolateViewTemplate(templateOrRenderer, data);
      return TarvaResponse.html(html);
    });
  }

  inertia(
    path: string,
    component: string,
    props: InertiaPropsInput = {},
  ): RouteBuilder {
    return this.get(path, (req) => inertiaResponse(req, component, props));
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
        handler: composeMiddleware(registry.resolveEntries(fb.middleware), fb.handler),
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

function isMiddlewareBypassed(
  entryNames: readonly string[],
  mw: Middleware,
  bypass: "all" | ReadonlySet<string> | undefined,
): boolean {
  if (!bypass) return false;
  if (bypass === "all") return true;
  if (mw.name && bypass.has(mw.name)) return true;
  for (const name of entryNames) {
    if (bypass.has(name)) return true;
  }
  return false;
}

export function composeMiddleware(
  middleware: readonly (Middleware | ResolvedMiddlewareEntry)[],
  handler: Handler,
): Handler {
  let next = handler;
  for (let i = middleware.length - 1; i >= 0; i--) {
    const raw = middleware[i]!;
    const mw = typeof raw === "function" ? raw : raw.middleware;
    const names = typeof raw === "function" ? (raw.name ? [raw.name] : []) : raw.names;
    const downstream = next;
    next = (req: TarvaRequest): TarvaResponse | Promise<TarvaResponse> => {
      const store = SCOPE.getStore();
      if (isMiddlewareBypassed(names, mw, store?.requestScope?.bypassMiddleware)) {
        return downstream(req);
      }
      if (isTerminableMiddleware(mw)) {
        const terminables = store?.terminables;
        if (terminables && !terminables.includes(mw)) {
          terminables.push(mw);
        }
      }
      return mw(req, downstream);
    };
  }
  return next;
}

function interpolateViewTemplate(template: string, data: Record<string, unknown>): string {
  if (!template.includes("{{")) return template;
  return template.replace(/\{\{\s*([A-Za-z0-9_.-]+)\s*\}\}/g, (match, key: string) => {
    const value = resolveViewKey(data, key);
    if (value === undefined) return match;
    return escapeHtmlBasic(String(value));
  });
}

function resolveViewKey(data: Record<string, unknown>, key: string): unknown {
  if (Object.prototype.hasOwnProperty.call(data, key)) return data[key];
  if (!key.includes(".")) return undefined;
  let cur: unknown = data;
  for (const part of key.split(".")) {
    if (cur === null || typeof cur !== "object" || !Object.prototype.hasOwnProperty.call(cur, part)) {
      return undefined;
    }
    cur = (cur as Record<string, unknown>)[part];
  }
  return cur;
}

function joinPaths(base: string, child: string): string {
  const a = base.replace(/\/+$/, "");
  const b = child.startsWith("/") ? child : `/${child}`;
  const joined = `${a}${b}`.replace(/\/+/g, "/");
  return joined.length > 1 && joined.endsWith("/") ? joined.slice(0, -1) : joined;
}

function singularizeParam(segment: string): string {
  const s = segment.replace(/[^A-Za-z0-9_]/g, "_");
  if (s.length > 3 && s.endsWith("ies")) return `${s.slice(0, -3)}y`;
  if (s.length > 3 && /(?:ses|xes|zes|ches|shes)$/.test(s)) return s.slice(0, -2);
  if (s.length > 1 && s.endsWith("s") && !s.endsWith("ss")) return s.slice(0, -1);
  return s;
}
