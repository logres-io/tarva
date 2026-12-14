import type { Middleware, MiddlewareRef } from "./types.js";

export type ParameterizedMiddlewareFactory = (arg: string) => Middleware;

export class MiddlewareRegistry {
  private readonly globalList: MiddlewareRef[] = [];
  private readonly aliases = new Map<string, Middleware>();
  private readonly parameterizedFactories = new Map<string, ParameterizedMiddlewareFactory>();
  private readonly groups = new Map<string, MiddlewareRef[]>();

  append(...middleware: MiddlewareRef[]): this {
    this.globalList.push(...middleware);
    return this;
  }

  prepend(...middleware: MiddlewareRef[]): this {
    this.globalList.unshift(...middleware);
    return this;
  }

  alias(name: string, middleware: Middleware): this {
    this.aliases.set(name, middleware);
    return this;
  }

  parameterized(name: string, factory: ParameterizedMiddlewareFactory): this {
    this.parameterizedFactories.set(name, factory);
    return this;
  }

  group(name: string, ...middleware: MiddlewareRef[]): this {
    this.groups.set(name, [...middleware]);
    return this;
  }

  appendToGroup(name: string, ...middleware: MiddlewareRef[]): this {
    const list = this.groups.get(name) ?? [];
    list.push(...middleware);
    this.groups.set(name, list);
    return this;
  }

  global(): readonly MiddlewareRef[] {
    return this.globalList;
  }

  resolve(refs: readonly MiddlewareRef[], excluded: ReadonlySet<string> = new Set()): Middleware[] {
    const out: Middleware[] = [];
    for (const ref of refs) {
      if (typeof ref === "function") {
        out.push(ref);
        continue;
      }
      if (excluded.has(ref)) continue;
      const group = this.groups.get(ref);
      if (group) {
        out.push(...this.resolve(group, excluded));
        continue;
      }
      const direct = this.aliases.get(ref);
      if (direct) {
        out.push(direct);
        continue;
      }
      const colon = ref.indexOf(":");
      if (colon > 0) {
        const key = ref.slice(0, colon);
        const arg = ref.slice(colon + 1);
        if (excluded.has(key)) continue;
        const factory = this.parameterizedFactories.get(key);
        if (factory) {
          out.push(factory(arg));
          continue;
        }
      }
      throw new Error(`middleware '${ref}' is not registered`);
    }
    return out;
  }
}
