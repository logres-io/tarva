import { randomUUID } from "node:crypto";
import type { Clock } from "./clock.js";
import { SystemClock } from "./clock.js";
import { Config, Env } from "./env.js";
import { MiddlewareRegistry } from "./http/middleware.js";
import { composeMiddleware, Router, RouteTable } from "./http/router.js";
import type { Handler, Middleware, SeroniRequest } from "./http/types.js";
import { HttpException, SeroniResponse, ValidationException } from "./http/types.js";
import { Logger } from "./logging.js";
import type { ScopeFrame, ServiceKey } from "./scope.js";
import { createContextBag, SCOPE } from "./scope.js";
import type { RunningServer, ServeOptions, ServerFactory } from "./server.js";

export interface BootContext {
  readonly config: Config;
  readonly clock: Clock;
  readonly logger: Logger;
  service<T>(key: ServiceKey<T>): T;
  onClose(hook: () => void | Promise<void>): void;
}

export type ServiceFactory<T> = (ctx: BootContext) => T;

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
  private serverFactory?: ServerFactory;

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

  withServer(factory: ServerFactory): this {
    this.serverFactory = factory;
    return this;
  }

  build(): Application {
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

    for (const reg of this.serviceRegs) {
      services.set(reg.key.id, reg.factory(bootCtx));
    }

    const routeTable = this.router.compile(this.middlewareRegistry);
    const globalMw = this.middlewareRegistry.resolve(this.middlewareRegistry.global());

    return new Application(
      this.config,
      this.appClock,
      logger,
      services,
      routeTable,
      globalMw,
      closeHooks,
      this.serverFactory,
    );
  }
}

export class Application {
  readonly name: string;
  readonly env: string;
  readonly debug: boolean;
  readonly logRequests: boolean;

  private readonly pipeline: Handler;

  constructor(
    readonly config: Config,
    readonly clock: Clock,
    readonly logger: Logger,
    private readonly services: Map<symbol, unknown>,
    readonly routeTable: RouteTable,
    globalMiddleware: readonly Middleware[],
    private readonly closeHooks: Array<() => void | Promise<void>>,
    private readonly serverFactory?: ServerFactory,
  ) {
    this.name = config.string("APP_NAME", "Seroni");
    this.env = config.string("APP_ENV", "local");
    this.debug = config.bool("APP_DEBUG", this.env !== "production");
    this.logRequests = config.bool("LOG_REQUESTS", this.env !== "testing");
    this.pipeline = composeMiddleware(globalMiddleware, (req) => this.dispatch(req));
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
  async handle(request: SeroniRequest): Promise<SeroniResponse> {
    const started = performance.now();
    const requestId = request.header("x-request-id") ?? randomUUID();
    const frame: ScopeFrame = {
      app: this,
      services: this.services,
      requestScope: {
        request,
        requestId,
        attributes: new Map(),
      },
      contextBag: createContextBag(),
    };

    let response: SeroniResponse;
    try {
      response = await SCOPE.run(frame, () => this.pipeline(request));
    } catch (err) {
      response = this.renderError(request, err);
    }

    response = response.withHeader("X-Request-Id", requestId);
    if (request.method === "HEAD") {
      response = response.withoutBody();
    }
    if (this.logRequests) {
      this.logger.info("request handled", {
        method: request.method,
        path: request.path,
        status: response.status,
        duration_ms: Number((performance.now() - started).toFixed(2)),
        request_id: requestId,
      });
    }
    return response;
  }

  /** Starts the configured HTTP server (`@seroni/runtime` → uWebSockets.js on Node, Bun.serve on Bun). */
  async serve(options?: ServeOptions): Promise<RunningServer> {
    if (!this.serverFactory) {
      throw new Error("no HTTP server configured: call .withServer(defaultServer()) on ApplicationBuilder");
    }
    const host = options?.host ?? this.config.string("HTTP_HOST", "127.0.0.1");
    const port = options?.port ?? this.config.int("HTTP_PORT", 8000);
    const adapter = this.serverFactory();
    return adapter.listen((req) => this.handle(req), { host, port });
  }

  async close(): Promise<void> {
    for (let i = this.closeHooks.length - 1; i >= 0; i--) {
      await this.closeHooks[i]!();
    }
  }

  private async dispatch(request: SeroniRequest): Promise<SeroniResponse> {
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

  private renderError(request: SeroniRequest, err: unknown): SeroniResponse {
    const valErr =
      err instanceof ValidationException
        ? err
        : err && typeof err === "object" && (err as { isSeroniValidationException?: boolean }).isSeroniValidationException
          ? (err as ValidationException)
          : undefined;
    if (valErr) {
      if (request.wantsJson()) {
        return SeroniResponse.json({ message: valErr.message, errors: valErr.errors }, 422);
      }
      return SeroniResponse.text(valErr.message, 422);
    }
    const httpErr =
      err instanceof HttpException
        ? err
        : err && typeof err === "object" && (err as { isSeroniHttpException?: boolean }).isSeroniHttpException
          ? (err as HttpException)
          : undefined;
    if (httpErr) {
      let res = request.wantsJson()
        ? SeroniResponse.json({ message: httpErr.message }, httpErr.status)
        : SeroniResponse.html(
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
      return SeroniResponse.json(payload, 500);
    }
    const detail = this.debug ? `<pre>${escapeHtml(error.stack ?? error.message)}</pre>` : "";
    return SeroniResponse.html(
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
