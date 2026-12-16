import {
  Current,
  TarvaResponse,
  type Middleware,
  type TarvaRequest,
} from "@tarva/core";
import { escapeHtml } from "./html.js";

export type InertiaPropValue =
  | unknown
  | LazyProp
  | DeferProp
  | MergeProp
  | AlwaysProp
  | ScrollProp
  | LiveProp;

export class LazyProp {
  constructor(readonly evaluate: () => unknown | Promise<unknown>) {}
}

export class DeferProp {
  constructor(
    readonly evaluate: () => unknown | Promise<unknown>,
    readonly group = "default",
  ) {}
}

export class MergeProp {
  constructor(readonly value: unknown | (() => unknown | Promise<unknown>)) {}
}

export class AlwaysProp {
  constructor(readonly value: unknown | (() => unknown | Promise<unknown>)) {}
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

export class ScrollProp {
  readonly wrapper: string;

  constructor(
    readonly value: unknown | (() => unknown | Promise<unknown>),
    readonly metadata?: ScrollMetadata,
    wrapper?: string,
  ) {
    this.wrapper = wrapper ?? metadata?.wrapper ?? "data";
  }
}

export class LiveProp {
  constructor(
    readonly channel: string,
    readonly event: string,
    readonly value: unknown | (() => unknown | Promise<unknown>),
  ) {}
}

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

export interface InertiaPage {
  readonly component: string;
  readonly props: Record<string, unknown>;
  readonly url: string;
  readonly version: string;
  readonly deferredProps?: Record<string, string[]>;
  readonly mergeProps?: string[];
  readonly prependProps?: string[];
  readonly scrollProps?: Record<string, InertiaScrollPropMeta>;
  readonly liveProps?: Record<string, InertiaLivePropMeta>;
}

const SHARED_PROPS_ATTR = "tarva.inertia.shared";
const VERSION_ATTR = "tarva.inertia.version";
const ROOT_TEMPLATE_ATTR = "tarva.inertia.root";

export type InertiaRootTemplate = (page: InertiaPage) => string;

function defaultRootTemplate(page: InertiaPage): string {
  const encoded = escapeHtml(JSON.stringify(page));
  return `<!doctype html>
<html lang="en">
<head><meta charset="utf-8" /><meta name="viewport" content="width=device-width,initial-scale=1" /></head>
<body><div id="app" data-page="${encoded}"></div></body>
</html>`;
}

export interface InertiaMiddlewareOptions {
  readonly version: string | (() => string);
  readonly share?: (req: TarvaRequest) => Record<string, InertiaPropValue> | Promise<Record<string, InertiaPropValue>>;
  readonly rootTemplate?: InertiaRootTemplate;
}

/**
 * Inertia v3 protocol middleware: enforces `X-Inertia-Version` (409 `X-Inertia-Location` reload
 * on mismatch), converts 302 redirects on PUT/PATCH/DELETE into 303, and binds shared props.
 */
export function inertiaMiddleware(options: InertiaMiddlewareOptions): Middleware {
  return async (req, next) => {
    const version = typeof options.version === "function" ? options.version() : options.version;
    Current.setRequestAttribute(VERSION_ATTR, version);
    Current.setRequestAttribute(ROOT_TEMPLATE_ATTR, options.rootTemplate ?? defaultRootTemplate);
    if (options.share) {
      Current.setRequestAttribute(SHARED_PROPS_ATTR, await options.share(req));
    }

    const isInertia = req.header("x-inertia")?.toLowerCase() === "true";
    const clientVersion = req.header("x-inertia-version");
    const fullUrl = req.rawQuery !== undefined ? `${req.path}?${req.rawQuery}` : req.path;
    if (isInertia && req.method === "GET" && clientVersion && clientVersion !== version) {
      return new TarvaResponse(
        409,
        [{ name: "X-Inertia-Location", value: fullUrl }],
        { kind: "empty" },
      );
    }

    const res = await next(req);
    if (
      isInertia &&
      res.status === 302 &&
      (req.method === "PUT" || req.method === "PATCH" || req.method === "DELETE")
    ) {
      return new TarvaResponse(303, res.headers, res.body);
    }
    return res;
  };
}

/**
 * Inertia v3 server protocol (`Inertia.render`, `optional`, `defer`, `merge`, `always`,
 * partial reloads via `X-Inertia-Partial-Data` & `X-Inertia-Partial-Component`).
 */
export const Inertia = {
  optional(fn: () => unknown | Promise<unknown>): LazyProp {
    return new LazyProp(fn);
  },

  defer(fn: () => unknown | Promise<unknown>, group = "default"): DeferProp {
    return new DeferProp(fn, group);
  },

  merge(value: unknown | (() => unknown | Promise<unknown>)): MergeProp {
    return new MergeProp(value);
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

  async render(
    req: TarvaRequest,
    component: string,
    props: Record<string, InertiaPropValue> = {},
  ): Promise<TarvaResponse> {
    const shared = Current.requestAttribute<Record<string, InertiaPropValue>>(SHARED_PROPS_ATTR) ?? {};
    const version = Current.requestAttribute<string>(VERSION_ATTR) ?? "1";
    const rootTemplate =
      Current.requestAttribute<InertiaRootTemplate>(ROOT_TEMPLATE_ATTR) ?? defaultRootTemplate;

    const mergedRaw: Record<string, InertiaPropValue> = { ...shared, ...props };
    const isInertia = req.header("x-inertia")?.toLowerCase() === "true";
    const partialComponent = req.header("x-inertia-partial-component");
    const partialDataHeader = req.header("x-inertia-partial-data");
    const isPartial =
      isInertia && partialComponent === component && typeof partialDataHeader === "string" && partialDataHeader.length > 0;
    const onlyKeys = isPartial
      ? new Set(partialDataHeader.split(",").map((s) => s.trim()).filter(Boolean))
      : undefined;
    const resetHeader = req.header("x-inertia-reset");
    const resetKeys = resetHeader
      ? new Set(resetHeader.split(",").map((s) => s.trim()).filter(Boolean))
      : new Set<string>();
    const scrollPrepend =
      req.header("x-inertia-infinite-scroll-merge-intent")?.toLowerCase() === "prepend";

    const resolvedProps: Record<string, unknown> = {};
    const deferredProps: Record<string, string[]> = {};
    const mergeProps: string[] = [];
    const prependProps: string[] = [];
    const scrollProps: Record<string, InertiaScrollPropMeta> = {};
    const liveProps: Record<string, InertiaLivePropMeta> = {};

    for (const [key, raw] of Object.entries(mergedRaw)) {
      if (raw instanceof AlwaysProp) {
        resolvedProps[key] = typeof raw.value === "function" ? await (raw.value as () => unknown)() : raw.value;
        continue;
      }

      if (isPartial && onlyKeys && !onlyKeys.has(key)) {
        continue;
      }

      if (raw instanceof LazyProp) {
        if (isPartial) {
          resolvedProps[key] = await raw.evaluate();
        }
        continue;
      }

      if (raw instanceof DeferProp) {
        if (isPartial) {
          resolvedProps[key] = await raw.evaluate();
        } else {
          let group = deferredProps[raw.group];
          if (!group) {
            group = [];
            deferredProps[raw.group] = group;
          }
          group.push(key);
        }
        continue;
      }

      if (raw instanceof MergeProp) {
        if (!resetKeys.has(key)) {
          mergeProps.push(key);
        }
        resolvedProps[key] = typeof raw.value === "function" ? await (raw.value as () => unknown)() : raw.value;
        continue;
      }

      if (raw instanceof ScrollProp) {
        const val = typeof raw.value === "function" ? await (raw.value as () => unknown)() : raw.value;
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
        resolvedProps[key] = typeof raw.value === "function" ? await (raw.value as () => unknown)() : raw.value;
        liveProps[key] = { channel: raw.channel, event: raw.event };
        continue;
      }

      resolvedProps[key] = typeof raw === "function" ? await (raw as () => unknown)() : raw;
    }

    const page: InertiaPage = {
      component,
      props: resolvedProps,
      url: req.rawQuery !== undefined ? `${req.path}?${req.rawQuery}` : req.path,
      version,
      ...(Object.keys(deferredProps).length > 0 ? { deferredProps } : {}),
      ...(mergeProps.length > 0 ? { mergeProps } : {}),
      ...(prependProps.length > 0 ? { prependProps } : {}),
      ...(Object.keys(scrollProps).length > 0 ? { scrollProps } : {}),
      ...(Object.keys(liveProps).length > 0 ? { liveProps } : {}),
    };

    if (isInertia) {
      return TarvaResponse.json(page)
        .withHeader("X-Inertia", "true")
        .withHeader("Vary", "X-Inertia");
    }
    return TarvaResponse.html(rootTemplate(page)).withHeader("Vary", "X-Inertia");
  },
} as const;
