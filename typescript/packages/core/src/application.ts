import { randomUUID } from "node:crypto";
import type { Clock } from "./clock.js";
import { SystemClock } from "./clock.js";
import {
  CPU_POOL_KEY,
  CpuPool,
  createCpuPool,
  type CpuPoolOptions,
  type CpuRunOptions,
  type CpuTaskFn,
} from "./cpu-pool.js";
import { Config, Env } from "./env.js";
import { MiddlewareRegistry, type ResolvedMiddlewareEntry } from "./http/middleware.js";
import { composeMiddleware, Router, RouteTable } from "./http/router.js";
import type { Handler, Middleware, TarvaRequest, TerminableMiddleware } from "./http/types.js";
import { HttpException, TarvaResponse, ValidationException } from "./http/types.js";
import { HTTP_CLIENT_KEY, HttpClientService } from "./http-client/service.js";
import {
  startQueueWorker,
  type QueueWorkerHandle,
  type StartQueueWorkerOptions,
} from "./isolated-worker.js";
import { Logger } from "./logging.js";
import type { ScopeFrame, ServiceKey } from "./scope.js";
import { createContextBag, SCOPE } from "./scope.js";
import type { RunningServer, ServeOptions, ServerFactory } from "./server.js";
import { isQueueWorker, resolveWorkerCount } from "./workers.js";

export interface BootContext {
  readonly config: Config;
  readonly clock: Clock;
  readonly logger: Logger;
  service<T>(key: ServiceKey<T>): T;
  onClose(hook: () => void | Promise<void>): void;
}

export type ServiceFactory<T> = (ctx: BootContext) => T;

export interface ServiceProvider {
  register?(builder: ApplicationBuilder): void;
  boot?(app: Application): void;
}

export type ErrorConstructor<E extends Error = Error> = abstract new (...args: never[]) => E;

export type ExceptionReporter<E = unknown> = (
  err: E,
  request?: TarvaRequest,
) => void | boolean | Promise<void | boolean>;

export type ExceptionRenderer<E = unknown> = (
  err: E,
  request: TarvaRequest,
) => TarvaResponse | undefined | Promise<TarvaResponse | undefined>;

export class ExceptionHandler {
  private readonly ignoredTypes: ErrorConstructor[] = [];
  private readonly reporters: Array<{
    readonly type?: ErrorConstructor;
    readonly fn: ExceptionReporter;
  }> = [];
  private readonly renderers: Array<{
    readonly type?: ErrorConstructor;
    readonly fn: ExceptionRenderer;
  }> = [];

  dontReport(...types: ErrorConstructor[]): this {
    this.ignoredTypes.push(...types);
    return this;
  }

  reportable<E extends Error>(type: ErrorConstructor<E>, fn: ExceptionReporter<E>): this;
  reportable(fn: ExceptionReporter<unknown>): this;
  reportable<E extends Error>(
    typeOrFn: ErrorConstructor<E> | ExceptionReporter<unknown>,
    maybeFn?: ExceptionReporter<E>,
  ): this {
    if (maybeFn) {
      this.reporters.push({
        type: typeOrFn as ErrorConstructor,
        fn: maybeFn as ExceptionReporter,
      });
    } else {
      this.reporters.push({ fn: typeOrFn as ExceptionReporter });
    }
    return this;
  }

  renderable<E extends Error>(type: ErrorConstructor<E>, fn: ExceptionRenderer<E>): this;
  renderable(fn: ExceptionRenderer<unknown>): this;
  renderable<E extends Error>(
    typeOrFn: ErrorConstructor<E> | ExceptionRenderer<unknown>,
    maybeFn?: ExceptionRenderer<E>,
  ): this {
    if (maybeFn) {
      this.renderers.push({
        type: typeOrFn as ErrorConstructor,
        fn: maybeFn as ExceptionRenderer,
      });
    } else {
      this.renderers.push({ fn: typeOrFn as ExceptionRenderer });
    }
    return this;
  }

  shouldReport(err: unknown): boolean {
    for (const ctor of this.ignoredTypes) {
      if (err instanceof ctor) return false;
    }
    return true;
  }

  async report(err: unknown, request?: TarvaRequest): Promise<void> {
    if (!this.shouldReport(err)) return;
    for (const r of this.reporters) {
      if (r.type && !(err instanceof r.type)) continue;
      const result = await r.fn(err, request);
      if (result === false) break;
    }
  }

  async render(err: unknown, request: TarvaRequest): Promise<TarvaResponse | undefined> {
    for (const r of this.renderers) {
      if (r.type && !(err instanceof r.type)) continue;
      const res = await r.fn(err, request);
      if (res !== undefined) return res;
    }
    return undefined;
  }
}

export interface HandleOptions {
  readonly attributes?: ReadonlyMap<string, unknown>;
  readonly onComplete?: (attributes: ReadonlyMap<string, unknown>) => void;
  /** Bypasses all middleware (`true` or `[]`) or specific named/grouped middleware during this request. */
  readonly withoutMiddleware?: boolean | readonly string[];
  /** When `true`, re-throws unhandled exceptions instead of converting them into HTTP error responses. */
  readonly withoutExceptionHandling?: boolean;
}

interface RegisteredService {
  readonly key: ServiceKey<unknown>;
  readonly factory: ServiceFactory<unknown>;
}

export class ApplicationBuilder {
  private readonly config: Config;
  private appClock: Clock = SystemClock;
  private readonly serviceRegs: RegisteredService[] = [];
  private readonly middlewareRegistry = new MiddlewareRegistry();
  private readonly router = new Router();
  private readonly exceptionHandler = new ExceptionHandler();
  private readonly providers: ServiceProvider[] = [];
  private serverFactory?: ServerFactory;
  private cpuPoolConfig?: CpuPoolOptions | CpuPool;

  constructor(env: Env) {
    this.config = new Config(env);
  }

  withClock(clock: Clock): this {
    this.appClock = clock;
    return this;
  }

  withServices<T>(key: ServiceKey<T>, factory: ServiceFactory<T>): this {
    this.serviceRegs.push({ key: key as ServiceKey<unknown>, factory });
    return this;
  }

  withMiddleware(configure: (m: MiddlewareRegistry) => void): this {
    configure(this.middlewareRegistry);
    return this;
  }

  withRouting(configure: (r: Router) => void): this {
    configure(this.router);
    return this;
  }

  withExceptions(configure: (exceptions: ExceptionHandler) => void): this {
    configure(this.exceptionHandler);
    return this;
  }

  withProvider(provider: ServiceProvider): this {
    this.providers.push(provider);
    return this;
  }

  withServer(factory: ServerFactory): this {
    this.serverFactory = factory;
    return this;
  }

  /** Configures the application's worker-thread CPU offload pool (auto-closed on `app.close()`). */
  withCpuPool(poolOrOptions: CpuPoolOptions | CpuPool = {}): this {
    this.cpuPoolConfig = poolOrOptions;
    return this;
  }

  build(): Application {
    for (let i = 0; i < this.providers.length; i++) {
      this.providers[i]!.register?.(this);
    }

    const logger = Logger.fromConfig(this.config, this.appClock);
    const services = new Map<symbol, unknown>();
    const closeHooks: Array<() => void | Promise<void>> = [];

    const bootCtx: BootContext = {
      config: this.config,
      clock: this.appClock,
      logger,
      service<T>(key: ServiceKey<T>): T {
        if (!services.has(key.id)) {
          throw new Error(`service '${key.name}' has not been registered yet`);
        }
        return services.get(key.id) as T;
      },
      onClose(hook) {
        closeHooks.push(hook);
      },
    };

    services.set(HTTP_CLIENT_KEY.id, new HttpClientService(bootCtx.clock));

    for (const reg of this.serviceRegs) {
      services.set(reg.key.id, reg.factory(bootCtx));
    }

    const routeTable = this.router.compile(this.middlewareRegistry);
    const globalMw = this.middlewareRegistry.resolveEntries(this.middlewareRegistry.global());

    let configuredCpuPool: CpuPool | undefined;
    let lazyCpuPoolOptions: CpuPoolOptions | undefined;
    if (this.cpuPoolConfig instanceof CpuPool) {
      configuredCpuPool = this.cpuPoolConfig;
      services.set(CPU_POOL_KEY.id, configuredCpuPool);
      closeHooks.push(() => configuredCpuPool!.close());
    } else if (this.cpuPoolConfig !== undefined) {
      lazyCpuPoolOptions = this.cpuPoolConfig;
      if (this.cpuPoolConfig.eager) {
        configuredCpuPool = createCpuPool(this.cpuPoolConfig);
        services.set(CPU_POOL_KEY.id, configuredCpuPool);
        closeHooks.push(() => configuredCpuPool!.close());
      }
    }

    const app = new Application(
      this.config,
      this.appClock,
      logger,
      services,
      routeTable,
      globalMw,
      closeHooks,
      this.exceptionHandler,
      this.serverFactory,
      configuredCpuPool,
      lazyCpuPoolOptions,
    );
    if (this.providers.length > 0) {
      app.call(() => {
        for (const provider of this.providers) {
          provider.boot?.(app);
        }
      });
    }
    return app;
  }
}

export class Application {
  readonly name: string;
  readonly env: string;
  readonly debug: boolean;
  readonly logRequests: boolean;

  private readonly pipeline: Handler;
  private cpuPoolInstance?: CpuPool;

  constructor(
    readonly config: Config,
    readonly clock: Clock,
    readonly logger: Logger,
    private readonly services: Map<symbol, unknown>,
    readonly routeTable: RouteTable,
    globalMiddleware: readonly (Middleware | ResolvedMiddlewareEntry)[],
    private readonly closeHooks: Array<() => void | Promise<void>>,
    private readonly exceptionHandler: ExceptionHandler = new ExceptionHandler(),
    private readonly serverFactory?: ServerFactory,
    initialCpuPool?: CpuPool,
    private readonly cpuPoolOptions?: CpuPoolOptions,
  ) {
    this.name = config.string("APP_NAME", "Tarva");
    this.env = config.string("APP_ENV", "local");
    this.debug = config.bool("APP_DEBUG", this.env !== "production");
    this.logRequests = config.bool("LOG_REQUESTS", this.env !== "testing");
    this.pipeline = composeMiddleware(globalMiddleware, (req) => this.dispatch(req));
    this.cpuPoolInstance = initialCpuPool;
  }

  static configure(env: Env = Env.system()): ApplicationBuilder {
    return new ApplicationBuilder(env);
  }

  routes(): RouteTable {
    return this.routeTable;
  }

  /** Runs `fn` with this application's ambient `AsyncLocalStorage` scope and services bound. */
  call<T>(fn: () => T): T {
    const frame: ScopeFrame = {
      app: this,
      services: this.services,
      contextBag: createContextBag(),
    };
    return SCOPE.run(frame, fn);
  }

  /** Temporarily swaps a registered service (for tests); returns a disposer restoring the original. */
  swap<T>(key: ServiceKey<T>, replacement: T): () => void {
    const hadPrev = this.services.has(key.id);
    const prev = this.services.get(key.id);
    this.services.set(key.id, replacement);
    return () => {
      if (hadPrev) this.services.set(key.id, prev);
      else this.services.delete(key.id);
    };
  }

  /** Serves one HTTP request inside an isolated `AsyncLocalStorage` scope with Laravel error shapes. */
  async handle(request: TarvaRequest, options?: HandleOptions): Promise<TarvaResponse> {
    const started = performance.now();
    const requestId = request.header("x-request-id") ?? randomUUID();
    const attributes = new Map<string, unknown>(options?.attributes);
    const terminables: TerminableMiddleware[] = [];
    const bypassMiddleware: "all" | ReadonlySet<string> | undefined =
      options?.withoutMiddleware === true
        ? "all"
        : Array.isArray(options?.withoutMiddleware)
          ? options.withoutMiddleware.length === 0
            ? "all"
            : new Set(options.withoutMiddleware)
          : undefined;
    const frame: ScopeFrame = {
      app: this,
      services: this.services,
      requestScope: {
        request,
        requestId,
        attributes,
        bypassMiddleware,
      },
      contextBag: createContextBag(),
      terminables,
    };

    const finalResponse = await SCOPE.run(frame, async () => {
      let res: TarvaResponse;
      try {
        res = await this.pipeline(request);
      } catch (err) {
        if (options?.withoutExceptionHandling) {
          throw err;
        }
        await this.exceptionHandler.report(err, request);
        const custom = await this.exceptionHandler.render(err, request);
        res = custom ?? this.renderError(request, err);
      }

      let out = res.withHeader("X-Request-Id", requestId);
      if (request.method === "HEAD") {
        out = out.withoutBody();
      }

      const finalRequest = frame.requestScope!.request;
      for (const mw of terminables) {
        try {
          await mw.terminate(finalRequest, out);
        } catch (err) {
          try {
            await this.exceptionHandler.report(err, finalRequest);
          } catch {
            // Never let a reporter error fail the HTTP response.
          }
        }
      }

      return out;
    });

    options?.onComplete?.(attributes);

    if (this.logRequests) {
      this.logger.info("request handled", {
        method: request.method,
        path: request.path,
        status: finalResponse.status,
        duration_ms: Number((performance.now() - started).toFixed(2)),
        request_id: requestId,
      });
    }
    return finalResponse;
  }

  /**
   * Starts the configured HTTP server (`@tarvajs/runtime` → uWebSockets.js on Node, Bun.serve on Bun).
   * Respects `options.workers` or `HTTP_WORKERS` (`1`, `N`, or `"auto"`).
   * In a dedicated queue worker process (`TARVA_WORKER_ROLE=queue`), skips binding HTTP cleanly.
   */
  async serve(options?: ServeOptions): Promise<RunningServer> {
    if (!this.serverFactory) {
      throw new Error("no HTTP server configured: call .withServer(defaultServer()) on ApplicationBuilder");
    }
    const host = options?.host ?? this.config.string("HTTP_HOST", "127.0.0.1");
    const port = options?.port ?? this.config.int("HTTP_PORT", 8000);
    if (isQueueWorker()) {
      return {
        engine: "queue-worker",
        host,
        port,
        url: "",
        workers: 0,
        close: async () => {},
      };
    }
    const rawWorkers = options?.workers ?? (this.config.string("HTTP_WORKERS", "") || undefined);
    const workers = resolveWorkerCount(rawWorkers);
    const adapter = this.serverFactory();
    return adapter.listen((req) => this.handle(req), {
      ...options,
      host,
      port,
      workers,
    });
  }

  /** Returns the application's worker-thread CPU offload pool (lazily created & wired into `app.close()`). */
  cpuPool(): CpuPool {
    if (!this.cpuPoolInstance) {
      const envSizeRaw = this.config.string("CPU_POOL_SIZE", "");
      const opts: CpuPoolOptions = {
        ...this.cpuPoolOptions,
      };
      if (opts.size === undefined && envSizeRaw) {
        opts.size = envSizeRaw.toLowerCase() === "auto" ? "auto" : resolveWorkerCount(envSizeRaw);
      }
      const pool = createCpuPool(opts);
      this.cpuPoolInstance = pool;
      this.services.set(CPU_POOL_KEY.id, pool);
      this.closeHooks.push(() => pool.close());
    }
    return this.cpuPoolInstance;
  }

  /** Offloads a CPU-heavy function or registered task name to the application's worker-thread pool. */
  cpu<I, O = unknown>(
    fnOrTaskName: CpuTaskFn<I, O> | string,
    input: I,
    options?: CpuRunOptions,
  ): Promise<O> {
    const pool = this.cpuPool();
    if (typeof fnOrTaskName === "string") {
      return pool.exec<I, O>(fnOrTaskName, input, options);
    }
    return pool.run<I, O>(fnOrTaskName, input, options);
  }

  /**
   * Starts a queue worker (inline, dedicated worker thread, or dedicated process) wired into
   * `app.close()`. Automatically skips inside HTTP worker processes so jobs run once.
   */
  async queue(options: StartQueueWorkerOptions): Promise<QueueWorkerHandle> {
    const handle = await startQueueWorker(options);
    if (handle.active) {
      this.closeHooks.push(() => handle.close());
    }
    return handle;
  }

  async close(): Promise<void> {
    for (let i = this.closeHooks.length - 1; i >= 0; i--) {
      await this.closeHooks[i]!();
    }
  }

  private async dispatch(request: TarvaRequest): Promise<TarvaResponse> {
    const match = this.routeTable.match(request.method, request.path);
    if (match.kind === "found") {
      const routed = request.withRoute(match.route.name, match.params);
      const scope = SCOPE.getStore();
      if (scope?.requestScope) {
        scope.requestScope.request = routed;
      }
      return match.route.handler(routed);
    }
    if (match.kind === "method_not_allowed") {
      throw new HttpException(405, "Method Not Allowed", [
        { name: "Allow", value: match.allowed.join(", ") },
      ]);
    }
    const fallback = this.routeTable.fallbackFor(request.method, request.path);
    if (fallback) {
      return fallback(request);
    }
    throw HttpException.notFound();
  }

  private renderError(request: TarvaRequest, err: unknown): TarvaResponse {
    const valErr =
      err instanceof ValidationException
        ? err
        : err && typeof err === "object" && (err as { isTarvaValidationException?: boolean }).isTarvaValidationException
          ? (err as ValidationException)
          : undefined;
    if (valErr) {
      if (request.wantsJson()) {
        return TarvaResponse.json({ message: valErr.message, errors: valErr.errors }, 422);
      }
      return TarvaResponse.text(valErr.message, 422);
    }
    const httpErr =
      err instanceof HttpException
        ? err
        : err && typeof err === "object" && (err as { isTarvaHttpException?: boolean }).isTarvaHttpException
          ? (err as HttpException)
          : undefined;
    if (httpErr) {
      let res = request.wantsJson()
        ? TarvaResponse.json({ message: httpErr.message }, httpErr.status)
        : TarvaResponse.html(
            `<!doctype html><html><head><meta charset="utf-8"><title>${httpErr.status}</title></head><body><h1>${httpErr.status}</h1><p>${escapeHtml(httpErr.message)}</p></body></html>`,
            httpErr.status,
          );
      for (const h of httpErr.headers) {
        res = res.withHeader(h.name, h.value);
      }
      return res;
    }
    const error = err instanceof Error ? err : new Error(String(err));
    if (request.wantsJson()) {
      const payload: Record<string, unknown> = { message: "Server Error" };
      if (this.debug) {
        payload["error"] = error.message;
        payload["exception"] = error.name;
      }
      return TarvaResponse.json(payload, 500);
    }
    const detail = this.debug ? `<pre>${escapeHtml(error.stack ?? error.message)}</pre>` : "";
    return TarvaResponse.html(
      `<!doctype html><html><head><meta charset="utf-8"><title>500 Server Error</title></head><body><h1>500</h1><p>Server Error</p>${detail}</body></html>`,
      500,
    );
  }
}

function escapeHtml(s: string): string {
  return s
    .replaceAll("&", "&amp;")
    .replaceAll("<", "&lt;")
    .replaceAll(">", "&gt;")
    .replaceAll('"', "&quot;");
}
