import {
  Current,
  ERRORS_SESSION_KEY,
  ERROR_BAGS_SESSION_KEY,
  Redirect,
  TarvaResponse,
  ValidationException,
  type Middleware,
  type TarvaRequest,
} from "@tarva/core";
import { Head } from "./head.js";
import { escapeHtml, rawHtml, type SafeHtml } from "./html.js";
import { Vite } from "./vite.js";

const SESSION_ATTR = "tarva.session";
const SHARED_PROPS_ATTR = "tarva.inertia.shared";
const VERSION_ATTR = "tarva.inertia.version";
const ROOT_TEMPLATE_ATTR = "tarva.inertia.root";
const STATE_ATTR = "tarva.inertia.state";

const FLASH_SESSION_KEY = "inertia.flash_data";
const CLEAR_HISTORY_SESSION_KEY = "inertia.clear_history";
const PRESERVE_FRAGMENT_SESSION_KEY = "inertia.preserve_fragment";
const DATA_INERTIA_KEY_RE = /^<[^>]*?\sdata-inertia=["']([^"']*)["']/i;

interface SessionLike {
  get<T = unknown>(key: string): T | undefined;
  has?(key: string): boolean;
  put?(key: string, value: unknown): void;
  flash(key: string, value: unknown): void;
  forget(key: string): void;
  keep?(...keys: (string | readonly string[])[]): void;
  reflash?(): void;
}

function getActiveSession(): SessionLike | undefined {
  return Current.requestAttribute<SessionLike>(SESSION_ATTR);
}

function nowMs(): number {
  return Current.hasApp() ? Current.app().clock.now().getTime() : Date.now();
}

function toStringList(input?: string | readonly string[]): string[] {
  if (input === undefined) return [];
  return typeof input === "string" ? [input] : [...input];
}

function parseHeaderList(header: string | undefined): string[] {
  if (!header) return [];
  return header
    .split(",")
    .map((s) => s.trim())
    .filter((s) => s.length > 0);
}

function isInertiaRequest(req: TarvaRequest): boolean {
  const value = req.header("x-inertia");
  return value !== undefined && value.toLowerCase() === "true";
}

function isRedirectStatus(status: number): boolean {
  return status >= 300 && status < 400;
}

function isPrefetchRequest(req: TarvaRequest): boolean {
  const purpose = req.header("purpose")?.toLowerCase();
  const secPurpose = req.header("sec-purpose")?.toLowerCase();
  return purpose === "prefetch" || secPurpose === "prefetch";
}

function ensureVaryInertia(res: TarvaResponse): TarvaResponse {
  for (const h of res.headers) {
    if (h.name.toLowerCase() === "vary") {
      const parts = h.value.split(",").map((p) => p.trim().toLowerCase());
      if (parts.includes("x-inertia")) {
        return res;
      }
    }
  }
  return res.withHeader("Vary", "X-Inertia");
}

function isValidationError(err: unknown): err is ValidationException {
  return (
    err instanceof ValidationException ||
    (err !== null &&
      typeof err === "object" &&
      (err as { isTarvaValidationException?: boolean }).isTarvaValidationException === true)
  );
}

export type RescueFallback = unknown | ((error: unknown) => unknown | Promise<unknown>);

interface RescuableProp {
  readonly isRescued: boolean;
  readonly hasFallback: boolean;
  readonly fallbackValue: RescueFallback;
  rescue(fallback?: RescueFallback): this;
}

abstract class BaseRescuableProp implements RescuableProp {
  private _rescued = false;
  private _hasFallback = false;
  private _fallback: RescueFallback = undefined;

  get isRescued(): boolean {
    return this._rescued;
  }

  get hasFallback(): boolean {
    return this._hasFallback;
  }

  get fallbackValue(): RescueFallback {
    return this._fallback;
  }

  /**
   * Catches errors thrown while evaluating this prop so the page still renders.
   * When a `fallback` value (or function `(err) => fallback`) is provided, that value is used;
   * otherwise the prop is omitted and recorded in `page.rescuedProps`.
   */
  rescue(...args: [] | [fallback: RescueFallback]): this {
    this._rescued = true;
    if (args.length > 0) {
      this._hasFallback = true;
      this._fallback = args[0];
    }
    return this;
  }
}

export class LazyProp extends BaseRescuableProp {
  constructor(readonly evaluate: () => unknown | Promise<unknown>) {
    super();
  }
}

export class DeferProp extends BaseRescuableProp {
  private _mergeMode: "none" | "append" | "prepend" | "deep" = "none";
  private readonly _matchOnFields: string[] = [];

  constructor(
    readonly evaluate: () => unknown | Promise<unknown>,
    readonly group = "default",
  ) {
    super();
  }

  get mergeMode(): "none" | "append" | "prepend" | "deep" {
    return this._mergeMode;
  }

  get matchOnFields(): readonly string[] {
    return this._matchOnFields;
  }

  merge(): this {
    this._mergeMode = "append";
    return this;
  }

  prepend(): this {
    this._mergeMode = "prepend";
    return this;
  }

  deepMerge(): this {
    this._mergeMode = "deep";
    return this;
  }

  matchOn(...fields: string[]): this {
    this._matchOnFields.push(...fields);
    return this;
  }
}

export interface MergePropOptions {
  readonly matchOn?: string | readonly string[];
  readonly appendAt?: string | readonly string[];
  readonly prependAt?: string | readonly string[];
}

export class MergeProp extends BaseRescuableProp {
  readonly matchOnFields: string[];
  readonly appendAtPaths: string[];
  readonly prependAtPaths: string[];

  constructor(
    readonly value: unknown | (() => unknown | Promise<unknown>),
    opts?: MergePropOptions,
  ) {
    super();
    this.matchOnFields = toStringList(opts?.matchOn);
    this.appendAtPaths = toStringList(opts?.appendAt);
    this.prependAtPaths = toStringList(opts?.prependAt);
  }

  matchOn(...fields: string[]): this {
    this.matchOnFields.push(...fields);
    return this;
  }

  appendAt(path: string): this {
    this.appendAtPaths.push(path);
    return this;
  }

  prependAt(path: string): this {
    this.prependAtPaths.push(path);
    return this;
  }
}

export interface PrependPropOptions {
  readonly matchOn?: string | readonly string[];
  readonly prependAt?: string | readonly string[];
}

export class PrependProp extends BaseRescuableProp {
  readonly matchOnFields: string[];
  readonly prependAtPaths: string[];

  constructor(
    readonly value: unknown | (() => unknown | Promise<unknown>),
    opts?: PrependPropOptions,
  ) {
    super();
    this.matchOnFields = toStringList(opts?.matchOn);
    this.prependAtPaths = toStringList(opts?.prependAt);
  }

  matchOn(...fields: string[]): this {
    this.matchOnFields.push(...fields);
    return this;
  }

  prependAt(path: string): this {
    this.prependAtPaths.push(path);
    return this;
  }
}

export interface DeepMergePropOptions {
  readonly matchOn?: string | readonly string[];
}

export class DeepMergeProp extends BaseRescuableProp {
  readonly matchOnFields: string[];

  constructor(
    readonly value: unknown | (() => unknown | Promise<unknown>),
    opts?: DeepMergePropOptions,
  ) {
    super();
    this.matchOnFields = toStringList(opts?.matchOn);
  }

  matchOn(...fields: string[]): this {
    this.matchOnFields.push(...fields);
    return this;
  }
}

export class OnceProp extends BaseRescuableProp {
  private _key: string | undefined;
  private _ttlMs: number | undefined;
  private _untilDate: Date | undefined;
  private _fresh = false;

  constructor(readonly value: unknown | (() => unknown | Promise<unknown>)) {
    super();
  }

  get onceKey(): string | undefined {
    return this._key;
  }

  get ttlMs(): number | undefined {
    return this._ttlMs;
  }

  get untilDate(): Date | undefined {
    return this._untilDate;
  }

  get isFresh(): boolean {
    return this._fresh;
  }

  /** Keeps this once-prop under `key` so multiple pages can share one cached copy. */
  as(key: string): this {
    this._key = key;
    return this;
  }

  /** Marks the client's cached copy to expire `ms` milliseconds after the page is sent. */
  expiresAfter(ms: number): this {
    this._ttlMs = ms;
    this._untilDate = undefined;
    return this;
  }

  /** Marks the client's cached copy to expire at the given `Date` (or epoch ms / ISO string). */
  until(date: Date | number | string): this {
    this._untilDate = date instanceof Date ? date : new Date(date);
    this._ttlMs = undefined;
    return this;
  }

  /** Forces the server to evaluate and send a fresh value even if the client already cached it. */
  fresh(flag = true): this {
    this._fresh = flag;
    return this;
  }
}

export class AlwaysProp extends BaseRescuableProp {
  constructor(readonly value: unknown | (() => unknown | Promise<unknown>)) {
    super();
  }
}

export class RescueProp extends BaseRescuableProp {
  constructor(
    readonly value: unknown | (() => unknown | Promise<unknown>),
    ...args: [] | [fallback: RescueFallback]
  ) {
    super();
    if (args.length > 0) {
      this.rescue(args[0]);
    } else {
      this.rescue();
    }
  }
}

export interface ScrollMetadata {
  readonly pageName?: string;
  readonly previousPage?: string | number | null;
  readonly nextPage?: string | number | null;
  readonly currentPage?: string | number | null;
  readonly wrapper?: string;
}

export interface Scrollable {
  scrollMetadata(): ScrollMetadata;
}

export class ScrollProp extends BaseRescuableProp {
  readonly wrapper: string;
  readonly matchOnFields: string[] = [];

  constructor(
    readonly value: unknown | (() => unknown | Promise<unknown>),
    readonly metadata?: ScrollMetadata,
    wrapper?: string,
  ) {
    super();
    this.wrapper = wrapper ?? metadata?.wrapper ?? "data";
  }

  matchOn(...fields: string[]): this {
    this.matchOnFields.push(...fields);
    return this;
  }
}

export class LiveProp extends BaseRescuableProp {
  constructor(
    readonly channel: string,
    readonly event: string,
    readonly value: unknown | (() => unknown | Promise<unknown>),
  ) {
    super();
  }
}

export type InertiaPropValue =
  | unknown
  | LazyProp
  | DeferProp
  | MergeProp
  | PrependProp
  | DeepMergeProp
  | OnceProp
  | AlwaysProp
  | RescueProp
  | ScrollProp
  | LiveProp;

export interface InertiaScrollPropMeta {
  readonly pageName: string;
  readonly previousPage: string | number | null;
  readonly nextPage: string | number | null;
  readonly currentPage: string | number | null;
}

export interface InertiaLivePropMeta {
  readonly channel: string;
  readonly event: string;
}

export interface InertiaOncePropMeta {
  readonly prop: string;
  readonly expiresAt: number | null;
}

export interface InertiaPage {
  readonly component: string;
  readonly props: Record<string, unknown>;
  readonly url: string;
  readonly version: string;
  readonly deferredProps?: Record<string, string[]>;
  readonly mergeProps?: string[];
  readonly prependProps?: string[];
  readonly deepMergeProps?: string[];
  readonly matchPropsOn?: string[];
  readonly onceProps?: Record<string, InertiaOncePropMeta>;
  readonly rescuedProps?: string[];
  readonly scrollProps?: Record<string, InertiaScrollPropMeta>;
  readonly liveProps?: Record<string, InertiaLivePropMeta>;
  readonly encryptHistory?: boolean;
  readonly clearHistory?: boolean;
  readonly preserveFragment?: boolean;
  readonly flash?: Record<string, unknown>;
}

export interface SsrPage {
  readonly head: readonly string[];
  readonly body: string;
}

export interface InertiaSsrOptions {
  readonly url?: string;
  readonly timeoutMs?: number;
  readonly fetchImpl?: typeof fetch;
  readonly vite?: Vite;
}

/**
 * Inertia v3 Server-Side Rendering client (`INERTIA_SSR`, `INERTIA_SSR_URL`).
 * Sends the serialized page object via HTTP POST to the SSR server (or Vite dev server's
 * `/__inertia_ssr` endpoint while running hot) and falls back gracefully to client-side
 * rendering (`undefined`) on any network failure, timeout, or non-200 response.
 */
export class InertiaSsr {
  readonly url: string;
  readonly timeoutMs: number;
  private readonly fetchImpl: typeof fetch;
  private readonly vite?: Vite;

  constructor(options: InertiaSsrOptions = {}) {
    this.url = (options.url ?? "http://127.0.0.1:13714").replace(/\/+$/, "");
    this.timeoutMs = options.timeoutMs ?? 5000;
    this.fetchImpl = options.fetchImpl ?? globalThis.fetch;
    this.vite = options.vite;
  }

  static fromEnv(
    config?: {
      bool(key: string, fallback?: boolean): boolean;
      string(key: string, fallback?: string): string;
    },
    options: Omit<InertiaSsrOptions, "url"> = {},
  ): InertiaSsr | undefined {
    let enabled = false;
    let url = "http://127.0.0.1:13714";

    if (config) {
      enabled = config.bool("INERTIA_SSR", false);
      url = config.string("INERTIA_SSR_URL", url);
    } else if (Current.hasApp()) {
      enabled = Current.app().config.bool("INERTIA_SSR", false);
      url = Current.app().config.string("INERTIA_SSR_URL", url);
    } else {
      const rawEnabled = process.env["INERTIA_SSR"]?.toLowerCase();
      enabled = rawEnabled === "true" || rawEnabled === "1" || rawEnabled === "yes";
      url = process.env["INERTIA_SSR_URL"] || url;
    }

    if (!enabled) {
      return undefined;
    }
    return new InertiaSsr({ ...options, url });
  }

  async render(page: InertiaPage | string): Promise<SsrPage | undefined> {
    const payload = typeof page === "string" ? page : JSON.stringify(page);
    const hot = (this.vite ?? (Vite.KEY.isBound() ? Vite.current() : undefined))?.hotUrl();
    const target = hot ? `${hot}/__inertia_ssr` : `${this.url}/render`;

    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), this.timeoutMs);
    if (typeof timer === "object" && timer !== null && "unref" in timer) {
      (timer as { unref?: () => void }).unref?.();
    }

    try {
      const res = await this.fetchImpl(target, {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
          Accept: "application/json",
        },
        body: payload,
        signal: controller.signal,
      });
      if (!res.ok) {
        return undefined;
      }
      const parsed: unknown = await res.json();
      if (parsed === null || typeof parsed !== "object" || Array.isArray(parsed)) {
        return undefined;
      }
      const obj = parsed as Record<string, unknown>;
      const head = Array.isArray(obj["head"])
        ? obj["head"].filter((item): item is string => typeof item === "string")
        : [];
      const body = typeof obj["body"] === "string" ? obj["body"] : "";
      if (!body) {
        return undefined;
      }
      return { head, body };
    } catch {
      return undefined;
    } finally {
      clearTimeout(timer);
    }
  }
}

export interface InertiaRootContext {
  readonly head: SafeHtml;
  readonly body: SafeHtml;
  readonly ssr: boolean;
}

export type InertiaRootTemplate = (page: InertiaPage, context?: InertiaRootContext) => string;

function mergeForeignHeadTags(serverTags: readonly string[], ssrHead: readonly string[]): string[] {
  if (ssrHead.length === 0) return [...serverTags];
  const keys = new Set<string>();
  for (const tag of serverTags) {
    const match = DATA_INERTIA_KEY_RE.exec(tag);
    if (match?.[1]) keys.add(match[1]);
  }
  const merged = [...serverTags];
  for (const element of ssrHead) {
    const match = DATA_INERTIA_KEY_RE.exec(element);
    if (!match?.[1] || !keys.has(match[1])) {
      merged.push(element);
    }
  }
  return merged;
}

function extractHeadTagsFromPage(page: InertiaPage): string[] {
  const headProp = page.props["head"];
  if (headProp instanceof Head) {
    return headProp.keyedTags();
  }
  if (Array.isArray(headProp)) {
    return headProp.filter((x): x is string => typeof x === "string" && x.length > 0);
  }
  const currentHead = Head.current();
  return currentHead.isEmpty() ? [] : currentHead.keyedTags();
}

function defaultRootTemplate(page: InertiaPage, context?: InertiaRootContext): string {
  const headHtml =
    context !== undefined
      ? context.head.value
      : extractHeadTagsFromPage(page).join("\n");
  const headBlock = headHtml.length > 0 ? `\n${headHtml}\n` : "";
  const bodyHtml =
    context !== undefined
      ? context.body.value
      : `<div id="app" data-page="${escapeHtml(JSON.stringify(page))}"></div>`;

  return `<!doctype html>
<html lang="en">
<head><meta charset="utf-8" /><meta name="viewport" content="width=device-width,initial-scale=1" />${headBlock}</head>
<body>${bodyHtml}</body>
</html>`;
}

interface InertiaRequestState {
  version: string;
  rootTemplate: InertiaRootTemplate;
  shared: Record<string, InertiaPropValue>;
  encryptHistory: boolean;
  clearHistory: boolean | undefined;
  preserveFragment: boolean | undefined;
  withoutSsr: boolean;
  ssr: InertiaSsr | undefined;
  allErrors: boolean;
  flash: Record<string, unknown>;
  flashConsumed: boolean;
  fromMiddleware: boolean;
}

function getOrCreateState(): InertiaRequestState {
  const existing = Current.requestAttribute<InertiaRequestState>(STATE_ATTR);
  if (existing) return existing;
  const fallbackShared =
    Current.requestAttribute<Record<string, InertiaPropValue>>(SHARED_PROPS_ATTR) ?? {};
  const state: InertiaRequestState = {
    version: Current.requestAttribute<string>(VERSION_ATTR) ?? "1",
    rootTemplate:
      Current.requestAttribute<InertiaRootTemplate>(ROOT_TEMPLATE_ATTR) ?? defaultRootTemplate,
    shared: { ...fallbackShared },
    encryptHistory: false,
    clearHistory: undefined,
    preserveFragment: undefined,
    withoutSsr: false,
    ssr: InertiaSsr.fromEnv(),
    allErrors: false,
    flash: {},
    flashConsumed: false,
    fromMiddleware: false,
  };
  Current.setRequestAttribute(STATE_ATTR, state);
  return state;
}

function formatFieldErrors(
  raw: Record<string, string | readonly string[]>,
  allErrors: boolean,
): Record<string, string | readonly string[]> {
  const out: Record<string, string | readonly string[]> = {};
  for (const [field, msgs] of Object.entries(raw)) {
    const list = Array.isArray(msgs) ? msgs.map(String) : [String(msgs)];
    if (list.length === 0) continue;
    out[field] = allErrors ? list : list[0]!;
  }
  return out;
}

function resolveValidationErrors(
  req: TarvaRequest,
  allErrors: boolean,
): Record<string, unknown> {
  const session = getActiveSession();
  if (!session) return {};

  const rawBags = session.get<Record<string, Record<string, string | readonly string[]>>>(
    ERROR_BAGS_SESSION_KEY,
  );
  const rawDefault = session.get<Record<string, string | readonly string[]>>(ERRORS_SESSION_KEY);
  const bagHeader = req.header("x-inertia-error-bag")?.trim();

  if (bagHeader) {
    const fromNamedBag =
      rawBags && typeof rawBags === "object" && !Array.isArray(rawBags)
        ? rawBags[bagHeader]
        : undefined;
    if (fromNamedBag && Object.keys(fromNamedBag).length > 0) {
      return { [bagHeader]: formatFieldErrors(fromNamedBag, allErrors) };
    }
    const fallbackSource =
      rawDefault && Object.keys(rawDefault).length > 0
        ? rawDefault
        : rawBags?.["default"];
    if (fallbackSource && Object.keys(fallbackSource).length > 0) {
      return { [bagHeader]: formatFieldErrors(fallbackSource, allErrors) };
    }
    return {};
  }

  const result: Record<string, unknown> = {};
  if (rawDefault && typeof rawDefault === "object" && !Array.isArray(rawDefault)) {
    Object.assign(result, formatFieldErrors(rawDefault, allErrors));
  }
  if (rawBags && typeof rawBags === "object" && !Array.isArray(rawBags)) {
    for (const [bagName, bagFields] of Object.entries(rawBags)) {
      if (!bagFields || typeof bagFields !== "object" || Object.keys(bagFields).length === 0) {
        continue;
      }
      if (bagName === "default") {
        Object.assign(result, formatFieldErrors(bagFields, allErrors));
      } else {
        result[bagName] = formatFieldErrors(bagFields, allErrors);
      }
    }
  }
  return result;
}

function unwrapForCoreRouter(value: InertiaPropValue): unknown {
  if (value instanceof LazyProp || value instanceof DeferProp) {
    return () => value.evaluate();
  }
  if (
    value instanceof AlwaysProp ||
    value instanceof MergeProp ||
    value instanceof PrependProp ||
    value instanceof DeepMergeProp ||
    value instanceof OnceProp ||
    value instanceof RescueProp ||
    value instanceof ScrollProp ||
    value instanceof LiveProp
  ) {
    return typeof value.value === "function" ? value.value : () => value.value;
  }
  return value;
}

function syncCoreSharedAttr(shared: Record<string, InertiaPropValue>): void {
  const coreShared: Record<string, unknown> = {};
  for (const [k, v] of Object.entries(shared)) {
    coreShared[k] = unwrapForCoreRouter(v);
  }
  Current.setRequestAttribute(SHARED_PROPS_ATTR, coreShared);
}

export interface InertiaMiddlewareOptions {
  readonly version?: string | (() => string);
  readonly share?: (
    req: TarvaRequest,
  ) => Record<string, InertiaPropValue> | Promise<Record<string, InertiaPropValue>>;
  readonly rootTemplate?: InertiaRootTemplate;
  readonly encryptHistory?: boolean;
  readonly allErrors?: boolean;
  readonly ssr?: InertiaSsr | InertiaSsrOptions | boolean;
  readonly vite?: Vite;
}

function resolveSsrOption(
  option: InertiaMiddlewareOptions["ssr"],
  vite?: Vite,
): InertiaSsr | undefined {
  if (option === false) return undefined;
  if (option instanceof InertiaSsr) return option;
  if (option === true) {
    const url = Current.hasApp()
      ? Current.app().config.string("INERTIA_SSR_URL", "http://127.0.0.1:13714")
      : (process.env["INERTIA_SSR_URL"] || "http://127.0.0.1:13714");
    return new InertiaSsr({ url, vite });
  }
  if (option && typeof option === "object") {
    return new InertiaSsr({ vite, ...option });
  }
  return InertiaSsr.fromEnv(undefined, { vite });
}

function resolveVersionOption(options: InertiaMiddlewareOptions): string {
  if (typeof options.version === "function") {
    return options.version();
  }
  if (typeof options.version === "string") {
    return options.version;
  }
  if (options.vite) {
    return options.vite.version();
  }
  if (Vite.KEY.isBound()) {
    return Vite.current().version();
  }
  return "1";
}

/**
 * Inertia v3 protocol middleware:
 * - Enforces `X-Inertia-Version` (409 `X-Inertia-Location` reload on mismatch, reflashing session)
 * - Shares `errors` (with `X-Inertia-Error-Bag` scoping), user shared props, and server `<head>` tags
 * - Cooperates with `@tarva/core`'s `Router.inertia(...)` request attributes
 * - Converts `302` redirects on `PUT`/`PATCH`/`DELETE` into `303`, preserves `#` fragment redirects
 *   as `409 X-Inertia-Redirect`, and keeps unrendered flash data alive across chained redirects
 * - Catches `ValidationException` on Inertia visits with active sessions to flash errors and redirect back
 */
export function inertiaMiddleware(options: InertiaMiddlewareOptions = {}): Middleware {
  const allErrors = options.allErrors ?? false;
  const defaultEncryptHistory = options.encryptHistory ?? false;
  const rootTemplate = options.rootTemplate ?? defaultRootTemplate;

  return async (req, next) => {
    const version = resolveVersionOption(options);
    const ssr = resolveSsrOption(options.ssr, options.vite);

    const isInertia = isInertiaRequest(req);
    const clientVersion = req.header("x-inertia-version");
    const fullUrl = req.rawQuery !== undefined ? `${req.path}?${req.rawQuery}` : req.path;
    if (isInertia && req.method === "GET" && clientVersion !== undefined && clientVersion !== version) {
      const session = getActiveSession();
      session?.reflash?.();
      return new TarvaResponse(
        409,
        [
          { name: "X-Inertia-Location", value: fullUrl },
          { name: "X-Inertia-Version", value: version },
        ],
        { kind: "empty" },
      );
    }

    const shared: Record<string, InertiaPropValue> = {
      errors: new AlwaysProp(() => resolveValidationErrors(req, allErrors)),
    };
    if (options.share) {
      Object.assign(shared, await options.share(req));
    }
    if (!Object.prototype.hasOwnProperty.call(shared, "head")) {
      shared["head"] = () => {
        const current = Head.current();
        return current.isEmpty() ? undefined : current.keyedTags();
      };
    }

    const state: InertiaRequestState = {
      version,
      rootTemplate,
      shared,
      encryptHistory: defaultEncryptHistory,
      clearHistory: undefined,
      preserveFragment: undefined,
      withoutSsr: false,
      ssr,
      allErrors,
      flash: {},
      flashConsumed: false,
      fromMiddleware: true,
    };

    Current.setRequestAttribute(STATE_ATTR, state);
    Current.setRequestAttribute(VERSION_ATTR, version);
    Current.setRequestAttribute(ROOT_TEMPLATE_ATTR, rootTemplate);
    syncCoreSharedAttr(shared);

    let res: TarvaResponse;
    try {
      res = await next(req);
    } catch (err) {
      if (isInertia && isValidationError(err)) {
        const session = getActiveSession();
        if (session) {
          const bag = req.header("x-inertia-error-bag")?.trim() || err.errorBag || "default";
          const status =
            req.method === "PUT" || req.method === "PATCH" || req.method === "DELETE" ? 303 : 302;
          res = Redirect.back(req, "/", status).withErrors(
            err.errors as Record<string, readonly string[]>,
            bag,
          );
        } else {
          throw err;
        }
      } else {
        throw err;
      }
    }

    const session = getActiveSession();
    if (session) {
      const hasPendingFlash = !state.flashConsumed && Object.keys(state.flash).length > 0;
      if (hasPendingFlash) {
        const existing = session.get<Record<string, unknown>>(FLASH_SESSION_KEY);
        const merged =
          existing && typeof existing === "object" && !Array.isArray(existing)
            ? { ...existing, ...state.flash }
            : { ...state.flash };
        session.flash(FLASH_SESSION_KEY, merged);
      } else if (isRedirectStatus(res.status) && session.get(FLASH_SESSION_KEY) !== undefined) {
        session.keep?.(FLASH_SESSION_KEY);
      }
    }

    res = ensureVaryInertia(res);

    if (isInertia) {
      if (
        res.status === 302 &&
        (req.method === "PUT" || req.method === "PATCH" || req.method === "DELETE")
      ) {
        res = new TarvaResponse(303, res.headers, res.body);
      }
      const location = res.header("location");
      if (
        isRedirectStatus(res.status) &&
        location &&
        location.includes("#") &&
        !isPrefetchRequest(req)
      ) {
        const preservedHeaders = res.headers.filter(
          (h) => h.name.toLowerCase() === "set-cookie",
        );
        res = ensureVaryInertia(
          new TarvaResponse(
            409,
            [...preservedHeaders, { name: "X-Inertia-Redirect", value: location }],
            { kind: "empty" },
          ),
        );
      }
    }

    return res;
  };
}

async function evaluatePropValue(
  rawValue: unknown | (() => unknown | Promise<unknown>),
  prop: RescuableProp,
  key: string,
  rescuedProps: string[],
): Promise<{ readonly include: boolean; readonly value: unknown }> {
  try {
    const evaluated =
      typeof rawValue === "function" ? await (rawValue as () => unknown)() : rawValue;
    return { include: true, value: evaluated };
  } catch (err) {
    if (!prop.isRescued) {
      throw err;
    }
    rescuedProps.push(key);
    if (prop.hasFallback) {
      const fb =
        typeof prop.fallbackValue === "function"
          ? await (prop.fallbackValue as (e: unknown) => unknown)(err)
          : prop.fallbackValue;
      return { include: true, value: fb };
    }
    return { include: false, value: undefined };
  }
}

function recordOnceMeta(
  onceProps: Record<string, InertiaOncePropMeta>,
  prop: OnceProp,
  key: string,
): string {
  const onceKey = prop.onceKey && prop.onceKey.length > 0 ? prop.onceKey : key;
  let expiresAt: number | null = null;
  if (prop.ttlMs !== undefined) {
    expiresAt = nowMs() + prop.ttlMs;
  } else if (prop.untilDate !== undefined) {
    expiresAt = prop.untilDate.getTime();
  }
  onceProps[onceKey] = { prop: key, expiresAt };
  return onceKey;
}

export type RescuableInertiaProp =
  | LazyProp
  | DeferProp
  | OnceProp
  | MergeProp
  | PrependProp
  | DeepMergeProp
  | AlwaysProp
  | ScrollProp
  | LiveProp
  | RescueProp;

function rescueInertia<T extends RescuableInertiaProp>(prop: T): T;
function rescueInertia<T extends RescuableInertiaProp>(prop: T, fallback: RescueFallback): T;
function rescueInertia(fn: () => unknown | Promise<unknown>): RescueProp;
function rescueInertia(fn: () => unknown | Promise<unknown>, fallback: RescueFallback): RescueProp;
function rescueInertia(
  propOrFn: RescuableInertiaProp | (() => unknown | Promise<unknown>),
  ...rest: [] | [fallback: RescueFallback]
): RescuableInertiaProp {
  if (propOrFn instanceof BaseRescuableProp) {
    return rest.length > 0 ? propOrFn.rescue(rest[0]) : propOrFn.rescue();
  }
  return rest.length > 0 ? new RescueProp(propOrFn, rest[0]) : new RescueProp(propOrFn);
}

function flashInertia(key: string, value: unknown): void;
function flashInertia(values: Record<string, unknown>): void;
function flashInertia(keyOrRecord: string | Record<string, unknown>, value?: unknown): void {
  const state = getOrCreateState();
  if (typeof keyOrRecord === "string") {
    state.flash[keyOrRecord] = value;
  } else {
    Object.assign(state.flash, keyOrRecord);
  }
  state.flashConsumed = false;

  // If `inertiaMiddleware` is not mounted, write directly to session flash so redirects carry it.
  if (!state.fromMiddleware) {
    const session = getActiveSession();
    if (session) {
      const existing = session.get<Record<string, unknown>>(FLASH_SESSION_KEY);
      const merged =
        existing && typeof existing === "object" && !Array.isArray(existing)
          ? { ...existing, ...state.flash }
          : { ...state.flash };
      session.flash(FLASH_SESSION_KEY, merged);
    }
  }
}

function renderInertia(
  req: TarvaRequest,
  component: string,
  props?: Record<string, InertiaPropValue>,
): Promise<TarvaResponse>;
function renderInertia(
  component: string,
  props?: Record<string, InertiaPropValue>,
): Promise<TarvaResponse>;
async function renderInertia(
  reqOrComponent: TarvaRequest | string,
  componentOrProps?: string | Record<string, InertiaPropValue>,
  maybeProps: Record<string, InertiaPropValue> = {},
): Promise<TarvaResponse> {
  let req: TarvaRequest;
  let component: string;
  let props: Record<string, InertiaPropValue>;

  if (typeof reqOrComponent === "string") {
    req = Current.request();
    component = reqOrComponent;
    props = (componentOrProps as Record<string, InertiaPropValue> | undefined) ?? {};
  } else {
    req = reqOrComponent;
    component = componentOrProps as string;
    props = maybeProps;
  }

  const state = Current.requestAttribute<InertiaRequestState>(STATE_ATTR);
  const shared =
    state?.shared ??
    Current.requestAttribute<Record<string, InertiaPropValue>>(SHARED_PROPS_ATTR) ??
    {};
  const version = state?.version ?? Current.requestAttribute<string>(VERSION_ATTR) ?? "1";
  const rootTemplate =
    state?.rootTemplate ??
    Current.requestAttribute<InertiaRootTemplate>(ROOT_TEMPLATE_ATTR) ??
    defaultRootTemplate;

  const mergedRaw: Record<string, InertiaPropValue> = { ...shared, ...props };
  const isInertia = isInertiaRequest(req);
  const partialComponent = req.header("x-inertia-partial-component");
  const partialOnlyList = parseHeaderList(req.header("x-inertia-partial-data"));
  const partialExceptList = parseHeaderList(req.header("x-inertia-partial-except"));
  const isPartial =
    isInertia &&
    partialComponent === component &&
    (partialOnlyList.length > 0 || partialExceptList.length > 0);
  const onlyKeys = isPartial && partialOnlyList.length > 0 ? new Set(partialOnlyList) : undefined;
  const exceptKeys =
    isPartial && partialExceptList.length > 0 ? new Set(partialExceptList) : undefined;
  const resetKeys = new Set(parseHeaderList(req.header("x-inertia-reset")));
  const exceptOnceKeys = new Set(parseHeaderList(req.header("x-inertia-except-once-props")));
  const scrollPrepend =
    req.header("x-inertia-infinite-scroll-merge-intent")?.toLowerCase() === "prepend";

  const resolvedProps: Record<string, unknown> = {};
  const deferredProps: Record<string, string[]> = {};
  const mergeProps: string[] = [];
  const prependProps: string[] = [];
  const deepMergeProps: string[] = [];
  const matchPropsOn: string[] = [];
  const onceProps: Record<string, InertiaOncePropMeta> = {};
  const rescuedProps: string[] = [];
  const scrollProps: Record<string, InertiaScrollPropMeta> = {};
  const liveProps: Record<string, InertiaLivePropMeta> = {};

  for (const [key, raw] of Object.entries(mergedRaw)) {
    if (raw instanceof AlwaysProp) {
      const res = await evaluatePropValue(raw.value, raw, key, rescuedProps);
      if (res.include) resolvedProps[key] = res.value;
      continue;
    }

    if (isPartial) {
      if (exceptKeys && exceptKeys.has(key)) {
        continue;
      }
      if (onlyKeys && !onlyKeys.has(key)) {
        continue;
      }
    }

    if (raw instanceof LazyProp) {
      if (isPartial && onlyKeys && onlyKeys.has(key)) {
        const res = await evaluatePropValue(raw.evaluate, raw, key, rescuedProps);
        if (res.include) resolvedProps[key] = res.value;
      }
      continue;
    }

    if (raw instanceof DeferProp) {
      if (isPartial && onlyKeys && onlyKeys.has(key)) {
        const res = await evaluatePropValue(raw.evaluate, raw, key, rescuedProps);
        if (res.include) {
          resolvedProps[key] = res.value;
          if (!resetKeys.has(key)) {
            if (raw.mergeMode === "append") mergeProps.push(key);
            else if (raw.mergeMode === "prepend") prependProps.push(key);
            else if (raw.mergeMode === "deep") deepMergeProps.push(key);
            for (const field of raw.matchOnFields) {
              matchPropsOn.push(`${key}.${field}`);
            }
          }
        }
      } else if (!isPartial) {
        let group = deferredProps[raw.group];
        if (!group) {
          group = [];
          deferredProps[raw.group] = group;
        }
        group.push(key);
      }
      continue;
    }

    if (raw instanceof OnceProp) {
      const onceKey = recordOnceMeta(onceProps, raw, key);
      if (isInertia && !isPartial && !raw.isFresh && exceptOnceKeys.has(onceKey)) {
        continue;
      }
      const res = await evaluatePropValue(raw.value, raw, key, rescuedProps);
      if (res.include) resolvedProps[key] = res.value;
      continue;
    }

    if (raw instanceof MergeProp) {
      const res = await evaluatePropValue(raw.value, raw, key, rescuedProps);
      if (res.include) {
        resolvedProps[key] = res.value;
        if (!resetKeys.has(key)) {
          if (raw.appendAtPaths.length > 0 || raw.prependAtPaths.length > 0) {
            for (const at of raw.appendAtPaths) mergeProps.push(`${key}.${at}`);
            for (const at of raw.prependAtPaths) prependProps.push(`${key}.${at}`);
          } else {
            mergeProps.push(key);
          }
          for (const field of raw.matchOnFields) {
            matchPropsOn.push(`${key}.${field}`);
          }
        }
      }
      continue;
    }

    if (raw instanceof PrependProp) {
      const res = await evaluatePropValue(raw.value, raw, key, rescuedProps);
      if (res.include) {
        resolvedProps[key] = res.value;
        if (!resetKeys.has(key)) {
          if (raw.prependAtPaths.length > 0) {
            for (const at of raw.prependAtPaths) prependProps.push(`${key}.${at}`);
          } else {
            prependProps.push(key);
          }
          for (const field of raw.matchOnFields) {
            matchPropsOn.push(`${key}.${field}`);
          }
        }
      }
      continue;
    }

    if (raw instanceof DeepMergeProp) {
      const res = await evaluatePropValue(raw.value, raw, key, rescuedProps);
      if (res.include) {
        resolvedProps[key] = res.value;
        if (!resetKeys.has(key)) {
          deepMergeProps.push(key);
          for (const field of raw.matchOnFields) {
            matchPropsOn.push(`${key}.${field}`);
          }
        }
      }
      continue;
    }

    if (raw instanceof RescueProp) {
      const res = await evaluatePropValue(raw.value, raw, key, rescuedProps);
      if (res.include) resolvedProps[key] = res.value;
      continue;
    }

    if (raw instanceof ScrollProp) {
      const res = await evaluatePropValue(raw.value, raw, key, rescuedProps);
      if (!res.include) continue;
      const val = res.value;
      resolvedProps[key] = val;
      const meta =
        raw.metadata ??
        (val !== null &&
        typeof val === "object" &&
        typeof (val as Partial<Scrollable>).scrollMetadata === "function"
          ? (val as Scrollable).scrollMetadata()
          : undefined);
      const wrapper = meta?.wrapper ?? raw.wrapper;
      if (!resetKeys.has(key)) {
        const targetPath = wrapper === "" ? key : `${key}.${wrapper}`;
        if (scrollPrepend) {
          prependProps.push(targetPath);
        } else {
          mergeProps.push(targetPath);
        }
        for (const field of raw.matchOnFields) {
          matchPropsOn.push(`${targetPath}.${field}`);
        }
      }
      if (meta) {
        scrollProps[key] = {
          pageName: meta.pageName ?? "page",
          previousPage: meta.previousPage ?? null,
          nextPage: meta.nextPage ?? null,
          currentPage: meta.currentPage ?? null,
        };
      }
      continue;
    }

    if (raw instanceof LiveProp) {
      const res = await evaluatePropValue(raw.value, raw, key, rescuedProps);
      if (res.include) {
        resolvedProps[key] = res.value;
        liveProps[key] = { channel: raw.channel, event: raw.event };
      }
      continue;
    }

    if (raw instanceof Head) {
      const tags = raw.keyedTags();
      if (tags.length > 0) {
        resolvedProps[key] = tags;
      }
      continue;
    }

    const evaluated = typeof raw === "function" ? await (raw as () => unknown)() : raw;
    if (key === "head" && evaluated === undefined) {
      continue;
    }
    resolvedProps[key] = evaluated;
  }

  const session = getActiveSession();

  let clearHistory = state?.clearHistory;
  if (session) {
    const sessionClear = session.get<boolean>(CLEAR_HISTORY_SESSION_KEY);
    if (sessionClear !== undefined) {
      session.forget(CLEAR_HISTORY_SESSION_KEY);
      if (clearHistory === undefined && sessionClear) {
        clearHistory = true;
      }
    }
  }

  let preserveFragment = state?.preserveFragment;
  if (session) {
    const sessionPreserve = session.get<boolean>(PRESERVE_FRAGMENT_SESSION_KEY);
    if (sessionPreserve !== undefined) {
      session.forget(PRESERVE_FRAGMENT_SESSION_KEY);
      if (preserveFragment === undefined && sessionPreserve) {
        preserveFragment = true;
      }
    }
  }

  const flashPayload: Record<string, unknown> = {};
  if (session) {
    const sessionFlash = session.get<Record<string, unknown>>(FLASH_SESSION_KEY);
    if (sessionFlash && typeof sessionFlash === "object" && !Array.isArray(sessionFlash)) {
      session.forget(FLASH_SESSION_KEY);
      Object.assign(flashPayload, sessionFlash);
    }
  }
  if (state && Object.keys(state.flash).length > 0) {
    Object.assign(flashPayload, state.flash);
    state.flash = {};
    state.flashConsumed = true;
  }

  const page: InertiaPage = {
    component,
    props: resolvedProps,
    url: req.rawQuery !== undefined ? `${req.path}?${req.rawQuery}` : req.path,
    version,
    ...(Object.keys(deferredProps).length > 0 ? { deferredProps } : {}),
    ...(mergeProps.length > 0 ? { mergeProps } : {}),
    ...(prependProps.length > 0 ? { prependProps } : {}),
    ...(deepMergeProps.length > 0 ? { deepMergeProps } : {}),
    ...(matchPropsOn.length > 0 ? { matchPropsOn } : {}),
    ...(Object.keys(onceProps).length > 0 ? { onceProps } : {}),
    ...(rescuedProps.length > 0 ? { rescuedProps } : {}),
    ...(Object.keys(scrollProps).length > 0 ? { scrollProps } : {}),
    ...(Object.keys(liveProps).length > 0 ? { liveProps } : {}),
    ...(state?.encryptHistory ? { encryptHistory: true } : {}),
    ...(clearHistory ? { clearHistory: true } : {}),
    ...(preserveFragment ? { preserveFragment: true } : {}),
    ...(Object.keys(flashPayload).length > 0 ? { flash: flashPayload } : {}),
  };

  if (isInertia) {
    return TarvaResponse.json(page)
      .withHeader("X-Inertia", "true")
      .withHeader("Vary", "X-Inertia");
  }

  const serverHeadTags = extractHeadTagsFromPage(page);
  const ssrClient = state ? state.ssr : InertiaSsr.fromEnv();
  let ssrResult: SsrPage | undefined;
  if (ssrClient && !state?.withoutSsr) {
    ssrResult = await ssrClient.render(page);
  }

  const finalHeadTags = ssrResult
    ? mergeForeignHeadTags(serverHeadTags, ssrResult.head)
    : serverHeadTags;
  const bodyMarkup = ssrResult
    ? ssrResult.body
    : `<div id="app" data-page="${escapeHtml(JSON.stringify(page))}"></div>`;

  const context: InertiaRootContext = {
    head: rawHtml(finalHeadTags.join("\n")),
    body: rawHtml(bodyMarkup),
    ssr: ssrResult !== undefined,
  };

  return TarvaResponse.html(rootTemplate(page, context)).withHeader("Vary", "X-Inertia");
}

/**
 * Inertia v3 server protocol (`Inertia.render`, `optional`, `defer`, `merge`, `prepend`,
 * `deepMerge`, `once`, `always`, `rescue`, `scroll`, `live`, `location`, `flash`,
 * `encryptHistory`, `clearHistory`, `preserveFragment`, `withoutSsr`, `share`).
 */
export const Inertia = {
  optional(fn: () => unknown | Promise<unknown>): LazyProp {
    return new LazyProp(fn);
  },

  defer(fn: () => unknown | Promise<unknown>, group = "default"): DeferProp {
    return new DeferProp(fn, group);
  },

  merge(
    value: unknown | (() => unknown | Promise<unknown>),
    opts?: MergePropOptions,
  ): MergeProp {
    return new MergeProp(value, opts);
  },

  prepend(
    value: unknown | (() => unknown | Promise<unknown>),
    opts?: PrependPropOptions,
  ): PrependProp {
    return new PrependProp(value, opts);
  },

  deepMerge(
    value: unknown | (() => unknown | Promise<unknown>),
    opts?: DeepMergePropOptions,
  ): DeepMergeProp {
    return new DeepMergeProp(value, opts);
  },

  once(value: unknown | (() => unknown | Promise<unknown>)): OnceProp {
    return new OnceProp(value);
  },

  always(value: unknown | (() => unknown | Promise<unknown>)): AlwaysProp {
    return new AlwaysProp(value);
  },

  scroll(
    value: unknown | (() => unknown | Promise<unknown>),
    metadata?: ScrollMetadata,
  ): ScrollProp {
    return new ScrollProp(value, metadata);
  },

  live(
    channel: string | { readonly name: string },
    event: string,
    value: unknown | (() => unknown | Promise<unknown>),
  ): LiveProp {
    const channelName = typeof channel === "string" ? channel : channel.name;
    return new LiveProp(channelName, event, value);
  },

  rescue: rescueInertia,

  /** Dynamically shares a prop for the current request's Inertia render. */
  share(key: string, value: InertiaPropValue): void {
    const state = getOrCreateState();
    state.shared[key] = value;
    syncCoreSharedAttr(state.shared);
  },

  /**
   * External/full-page redirect: returns `409 Conflict` with `X-Inertia-Location` on Inertia
   * visits, or a standard `302` redirect on normal browser requests.
   */
  location(url: string, req?: TarvaRequest): TarvaResponse {
    const request = req ?? (Current.inRequest() ? Current.request() : undefined);
    if (request && isInertiaRequest(request)) {
      return ensureVaryInertia(
        new TarvaResponse(409, [{ name: "X-Inertia-Location", value: url }], { kind: "empty" }),
      );
    }
    return TarvaResponse.redirect(url, 302);
  },

  /** Enables or disables Inertia v3 history encryption for this page. */
  encryptHistory(flag = true): void {
    getOrCreateState().encryptHistory = flag;
  },

  /**
   * Instructs the client to clear its encrypted history on the next rendered page.
   * Persists in session across redirects when `startSession` is mounted, and also takes effect
   * on same-request renders.
   */
  clearHistory(flag = true): void {
    getOrCreateState().clearHistory = flag;
    const session = getActiveSession();
    if (session) {
      if (flag) {
        session.put?.(CLEAR_HISTORY_SESSION_KEY, true);
      } else {
        session.forget(CLEAR_HISTORY_SESSION_KEY);
      }
    }
  },

  /**
   * Instructs the client to preserve the URL hash fragment across the next page render / redirect.
   */
  preserveFragment(flag = true): void {
    getOrCreateState().preserveFragment = flag;
    const session = getActiveSession();
    if (session) {
      if (flag) {
        session.put?.(PRESERVE_FRAGMENT_SESSION_KEY, true);
      } else {
        session.forget(PRESERVE_FRAGMENT_SESSION_KEY);
      }
    }
  },

  /** Disables server-side rendering for the current page, forcing client-side rendering. */
  withoutSsr(): void {
    getOrCreateState().withoutSsr = true;
  },

  flash: flashInertia,

  render: renderInertia,
} as const;
