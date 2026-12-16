import { AsyncLocalStorage } from "node:async_hooks";
import type { Application } from "./application.js";
import type { TarvaRequest, TerminableMiddleware } from "./http/types.js";

/**
 * Strongly-typed key for a service bound inside an Application's ambient AsyncLocalStorage scope
 * (matching Tarva Java's `ServiceKey<T>` on `ScopedValue` — zero reflection, zero DI container).
 */
export class ServiceKey<T> {
  readonly id: symbol;

  private constructor(readonly name: string) {
    this.id = Symbol.for(`tarva.service.${name}`);
  }

  static create<T>(name: string): ServiceKey<T> {
    return new ServiceKey<T>(name);
  }

  get(): T {
    return Current.service(this);
  }

  isBound(): boolean {
    return Current.hasService(this);
  }
}

export interface RequestScope {
  request: TarvaRequest;
  readonly requestId: string;
  readonly attributes: Map<string, unknown>;
  readonly bypassMiddleware?: "all" | ReadonlySet<string>;
}

export interface ContextBag {
  readonly visible: Map<string, unknown>;
  readonly hidden: Map<string, unknown>;
  readonly stacks: Map<string, unknown[]>;
}

export interface ScopeFrame {
  readonly app: Application;
  readonly services: Map<symbol, unknown>;
  readonly requestScope?: RequestScope;
  readonly contextBag: ContextBag;
  readonly terminables?: TerminableMiddleware[];
}

const GLOBAL_SCOPE_KEY = Symbol.for("tarva.core.scope");
const g = globalThis as Record<symbol, unknown>;
export const SCOPE: AsyncLocalStorage<ScopeFrame> =
  (g[GLOBAL_SCOPE_KEY] as AsyncLocalStorage<ScopeFrame> | undefined) ??
  ((g[GLOBAL_SCOPE_KEY] = new AsyncLocalStorage<ScopeFrame>()) as AsyncLocalStorage<ScopeFrame>);

export function createContextBag(): ContextBag {
  return {
    visible: new Map(),
    hidden: new Map(),
    stacks: new Map(),
  };
}

/**
 * Ambient access to the active Application, Request, and bound services via `AsyncLocalStorage`
 * (works identically on Node.js and Bun).
 */
export const Current = {
  hasApp(): boolean {
    return SCOPE.getStore() !== undefined;
  },

  app(): Application {
    const store = SCOPE.getStore();
    if (!store) {
      throw new Error("no application in scope: this runs outside a request, command, or app.call()");
    }
    return store.app;
  },

  inRequest(): boolean {
    return SCOPE.getStore()?.requestScope !== undefined;
  },

  request(): TarvaRequest {
    const req = SCOPE.getStore()?.requestScope?.request;
    if (!req) {
      throw new Error("no request in scope");
    }
    return req;
  },

  requestId(): string | undefined {
    return SCOPE.getStore()?.requestScope?.requestId;
  },

  updateRequest(updated: TarvaRequest): void {
    const rs = SCOPE.getStore()?.requestScope;
    if (rs) {
      rs.request = updated;
    }
  },

  requestAttribute<T = unknown>(key: string): T | undefined {
    return SCOPE.getStore()?.requestScope?.attributes.get(key) as T | undefined;
  },

  setRequestAttribute(key: string, value: unknown): void {
    SCOPE.getStore()?.requestScope?.attributes.set(key, value);
  },

  hasService<T>(key: ServiceKey<T>): boolean {
    return SCOPE.getStore()?.services.has(key.id) ?? false;
  },

  service<T>(key: ServiceKey<T>): T {
    const store = SCOPE.getStore();
    if (!store || !store.services.has(key.id)) {
      throw new Error(`service '${key.name}' is not bound in the current scope`);
    }
    return store.services.get(key.id) as T;
  },
};

/**
 * Request-scoped structured logging & async-job context (matching Laravel's `Context::` and
 * Tarva Java's `dev.tarva.context.Context`).
 */
export const Context = {
  add(key: string, value: unknown): void {
    SCOPE.getStore()?.contextBag.visible.set(key, value);
  },

  addHidden(key: string, value: unknown): void {
    SCOPE.getStore()?.contextBag.hidden.set(key, value);
  },

  get<T = unknown>(key: string): T | undefined {
    return SCOPE.getStore()?.contextBag.visible.get(key) as T | undefined;
  },

  getHidden<T = unknown>(key: string): T | undefined {
    return SCOPE.getStore()?.contextBag.hidden.get(key) as T | undefined;
  },

  push(key: string, ...values: unknown[]): void {
    const bag = SCOPE.getStore()?.contextBag;
    if (!bag) return;
    let stack = bag.stacks.get(key);
    if (!stack) {
      stack = [];
      bag.stacks.set(key, stack);
    }
    stack.push(...values);
  },

  all(): Record<string, unknown> {
    const bag = SCOPE.getStore()?.contextBag;
    if (!bag) return {};
    const out: Record<string, unknown> = {};
    for (const [k, v] of bag.visible) out[k] = v;
    for (const [k, v] of bag.stacks) out[k] = [...v];
    return out;
  },

  allHidden(): Record<string, unknown> {
    const bag = SCOPE.getStore()?.contextBag;
    if (!bag) return {};
    const out: Record<string, unknown> = {};
    for (const [k, v] of bag.hidden) out[k] = v;
    return out;
  },

  forget(key: string): void {
    const bag = SCOPE.getStore()?.contextBag;
    if (!bag) return;
    bag.visible.delete(key);
    bag.hidden.delete(key);
    bag.stacks.delete(key);
  },
};
