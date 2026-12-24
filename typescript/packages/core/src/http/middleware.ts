import type { Middleware, MiddlewareRef } from "./types.js";

export type ParameterizedMiddlewareFactory = (arg: string) => Middleware;

export interface WebDefaultsOptions {
  readonly encryptCookies?: Middleware;
  readonly startSession?: Middleware;
  readonly csrf?: Middleware;
  readonly extra?: readonly MiddlewareRef[];
  readonly groupName?: string;
}

export interface ResolvedMiddlewareEntry {
  readonly middleware: Middleware;
  readonly names: readonly string[];
}

export class MiddlewareRegistry {
  private readonly globalList: MiddlewareRef[] = [];
  private readonly aliases = new Map<string, Middleware>();
  private readonly parameterizedFactories = new Map<string, ParameterizedMiddlewareFactory>();
  private readonly groups = new Map<string, MiddlewareRef[]>();
  private priorityItems: MiddlewareRef[] = [];

  append(...middleware: MiddlewareRef[]): this {
    this.globalList.push(...middleware);
    return this;
  }

  prepend(...middleware: MiddlewareRef[]): this {
    this.globalList.unshift(...middleware);
    return this;
  }

  /** Removes matching middleware references from the global middleware stack. */
  remove(...middleware: MiddlewareRef[]): this {
    if (middleware.length === 0) return this;
    for (let i = this.globalList.length - 1; i >= 0; i--) {
      const current = this.globalList[i]!;
      if (middleware.some((target) => this.matchesRef(current, target))) {
        this.globalList.splice(i, 1);
      }
    }
    return this;
  }

  /**
   * Replaces a registered middleware alias (by name) or matching global/aliased/grouped middleware
   * function with `replacement`.
   */
  replace(nameOrMiddleware: string | Middleware, replacement: Middleware): this {
    if (typeof nameOrMiddleware === "string") {
      if (this.aliases.has(nameOrMiddleware)) {
        this.aliases.set(nameOrMiddleware, replacement);
        return this;
      }
      let replacedGlobal = false;
      for (let i = 0; i < this.globalList.length; i++) {
        if (this.globalList[i] === nameOrMiddleware) {
          this.globalList[i] = replacement;
          replacedGlobal = true;
        }
      }
      if (replacedGlobal) return this;
      throw new Error(`middleware alias '${nameOrMiddleware}' is not registered`);
    }

    let found = false;
    for (let i = 0; i < this.globalList.length; i++) {
      if (this.globalList[i] === nameOrMiddleware) {
        this.globalList[i] = replacement;
        found = true;
      }
    }
    for (const [aliasName, mw] of this.aliases.entries()) {
      if (mw === nameOrMiddleware) {
        this.aliases.set(aliasName, replacement);
        found = true;
      }
    }
    for (const members of this.groups.values()) {
      for (let i = 0; i < members.length; i++) {
        if (members[i] === nameOrMiddleware) {
          members[i] = replacement;
          found = true;
        }
      }
    }
    if (!found) {
      throw new Error("middleware to replace is not registered");
    }
    for (let i = 0; i < this.priorityItems.length; i++) {
      if (this.priorityItems[i] === nameOrMiddleware) {
        this.priorityItems[i] = replacement;
      }
    }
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

  prependToGroup(name: string, ...middleware: MiddlewareRef[]): this {
    const list = this.groups.get(name) ?? [];
    list.unshift(...middleware);
    this.groups.set(name, list);
    return this;
  }

  removeFromGroup(name: string, ...middleware: MiddlewareRef[]): this {
    const list = this.groups.get(name);
    if (!list || middleware.length === 0) return this;
    for (let i = list.length - 1; i >= 0; i--) {
      const current = list[i]!;
      if (middleware.some((target) => this.matchesRef(current, target))) {
        list.splice(i, 1);
      }
    }
    return this;
  }

  replaceInGroup(name: string, target: MiddlewareRef, replacement: MiddlewareRef): this {
    const list = this.groups.get(name);
    if (!list) {
      throw new Error(`middleware group '${name}' is not registered`);
    }
    for (let i = 0; i < list.length; i++) {
      if (this.matchesRef(list[i]!, target)) {
        list[i] = replacement;
      }
    }
    return this;
  }

  /**
   * Registers the standard Laravel-style `web` middleware aliases (`encrypt_cookies`,
   * `start_session`, `csrf`) and group (`"web"` by default) without coupling `@tarvajs/core` to
   * `@tarvajs/security`.
   */
  webDefaults(options: WebDefaultsOptions): this {
    const members: MiddlewareRef[] = [];
    if (options.encryptCookies) {
      this.alias("encrypt_cookies", options.encryptCookies);
      members.push("encrypt_cookies");
    }
    if (options.startSession) {
      this.alias("start_session", options.startSession);
      members.push("start_session");
    }
    if (options.csrf) {
      this.alias("csrf", options.csrf);
      members.push("csrf");
    }
    if (options.extra && options.extra.length > 0) {
      members.push(...options.extra);
    }
    this.group(options.groupName ?? "web", ...members);
    return this;
  }

  /** Sets the middleware priority list used to stably sort resolved middleware chains. */
  priority(...refs: MiddlewareRef[]): this {
    const next: MiddlewareRef[] = [];
    for (const ref of refs) {
      if (!next.includes(ref)) next.push(ref);
    }
    this.priorityItems = next;
    return this;
  }

  /** Prepends one or more middleware references to the front (highest priority) of the priority list. */
  prependToPriorityList(...refs: MiddlewareRef[]): this {
    if (refs.length === 0) return this;
    const deduped: MiddlewareRef[] = [];
    for (const ref of refs) {
      if (!deduped.includes(ref)) deduped.push(ref);
    }
    const remaining = this.priorityItems.filter((item) => !deduped.includes(item));
    this.priorityItems = [...deduped, ...remaining];
    return this;
  }

  /** Appends one or more middleware references to the end (lowest priority) of the priority list. */
  appendToPriorityList(...refs: MiddlewareRef[]): this {
    if (refs.length === 0) return this;
    const deduped: MiddlewareRef[] = [];
    for (const ref of refs) {
      if (!deduped.includes(ref)) deduped.push(ref);
    }
    const remaining = this.priorityItems.filter((item) => !deduped.includes(item));
    this.priorityItems = [...remaining, ...deduped];
    return this;
  }

  priorities(): readonly MiddlewareRef[] {
    return this.priorityItems;
  }

  global(): readonly MiddlewareRef[] {
    return this.globalList;
  }

  resolve(refs: readonly MiddlewareRef[], excluded: ReadonlySet<string> = new Set()): Middleware[] {
    return this.resolveEntries(refs, excluded).map((entry) => entry.middleware);
  }

  resolveEntries(
    refs: readonly MiddlewareRef[],
    excluded: ReadonlySet<string> = new Set(),
  ): ResolvedMiddlewareEntry[] {
    const expanded: ResolvedMiddlewareEntry[] = [];
    this.expandRefs(refs, excluded, expanded, new Set());
    return this.sortByPriority(expanded);
  }

  private expandRefs(
    refs: readonly MiddlewareRef[],
    excluded: ReadonlySet<string>,
    out: ResolvedMiddlewareEntry[],
    groupPath: Set<string>,
  ): void {
    for (const ref of refs) {
      if (typeof ref === "function") {
        const fnNames = ref.name ? [ref.name, ...groupPath] : [...groupPath];
        out.push({ middleware: ref, names: fnNames });
        continue;
      }
      if (excluded.has(ref)) continue;

      const group = this.groups.get(ref);
      if (group) {
        if (groupPath.has(ref)) {
          throw new Error(`middleware group '${ref}' contains itself`);
        }
        groupPath.add(ref);
        this.expandRefs(group, excluded, out, groupPath);
        groupPath.delete(ref);
        continue;
      }

      const direct = this.aliases.get(ref);
      if (direct) {
        const directNames = direct.name ? [ref, direct.name, ...groupPath] : [ref, ...groupPath];
        out.push({ middleware: direct, names: directNames });
        continue;
      }

      const colon = ref.indexOf(":");
      if (colon > 0) {
        const key = ref.slice(0, colon);
        const arg = ref.slice(colon + 1);
        if (excluded.has(key)) continue;
        const factory = this.parameterizedFactories.get(key);
        if (factory) {
          out.push({ middleware: factory(arg), names: [ref, key, ...groupPath] });
          continue;
        }
      }

      throw new Error(`middleware '${ref}' is not registered`);
    }
  }

  private sortByPriority(entries: ResolvedMiddlewareEntry[]): ResolvedMiddlewareEntry[] {
    if (this.priorityItems.length === 0 || entries.length <= 1) {
      return entries;
    }

    const list = [...entries];
    // Exact Laravel SortedMiddleware algorithm: prioritized entries are stably ordered by their
    // priority index while non-prioritized entries keep their relative positions.
    let moved = true;
    while (moved) {
      moved = false;
      let lastIndex: number | undefined;
      let lastPriorityIndex: number | undefined;

      for (let i = 0; i < list.length; i++) {
        const priorityIndex = this.priorityIndexOf(list[i]!);
        if (priorityIndex === undefined) continue;

        if (lastPriorityIndex !== undefined && priorityIndex < lastPriorityIndex) {
          const [item] = list.splice(i, 1);
          list.splice(lastIndex!, 0, item!);
          moved = true;
          break;
        }

        lastIndex = i;
        lastPriorityIndex = priorityIndex;
      }
    }

    return list;
  }

  private priorityIndexOf(entry: ResolvedMiddlewareEntry): number | undefined {
    for (let i = 0; i < this.priorityItems.length; i++) {
      const candidate = this.priorityItems[i]!;
      if (typeof candidate === "function") {
        if (entry.middleware === candidate) return i;
      } else {
        if (entry.names.includes(candidate)) return i;
        if (this.aliases.get(candidate) === entry.middleware) return i;
      }
    }
    return undefined;
  }

  private matchesRef(current: MiddlewareRef, target: MiddlewareRef): boolean {
    if (current === target) return true;
    if (typeof current === "string" && typeof target === "function") {
      return this.aliases.get(current) === target;
    }
    if (typeof current === "function" && typeof target === "string") {
      return this.aliases.get(target) === current;
    }
    return false;
  }
}
