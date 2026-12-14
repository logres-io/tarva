import {
  Current,
  SeroniResponse,
  type Middleware,
  type SeroniRequest,
} from "@seroni/core";
import { escapeHtml } from "./html.js";

export type InertiaPropValue =
  | unknown
  | LazyProp
  | DeferProp
  | MergeProp
  | AlwaysProp;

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

export interface InertiaPage {
  readonly component: string;
  readonly props: Record<string, unknown>;
  readonly url: string;
  readonly version: string;
  readonly deferredProps?: Record<string, string[]>;
  readonly mergeProps?: string[];
}

const SHARED_PROPS_ATTR = "seroni.inertia.shared";
const VERSION_ATTR = "seroni.inertia.version";
const ROOT_TEMPLATE_ATTR = "seroni.inertia.root";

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
  readonly share?: (req: SeroniRequest) => Record<string, InertiaPropValue> | Promise<Record<string, InertiaPropValue>>;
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
      return new SeroniResponse(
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
      return new SeroniResponse(303, res.headers, res.body);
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

  async render(
    req: SeroniRequest,
    component: string,
    props: Record<string, InertiaPropValue> = {},
  ): Promise<SeroniResponse> {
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

    const resolvedProps: Record<string, unknown> = {};
    const deferredProps: Record<string, string[]> = {};
    const mergeProps: string[] = [];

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
        mergeProps.push(key);
        resolvedProps[key] = typeof raw.value === "function" ? await (raw.value as () => unknown)() : raw.value;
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
    };

    if (isInertia) {
      return SeroniResponse.json(page)
        .withHeader("X-Inertia", "true")
        .withHeader("Vary", "X-Inertia");
    }
    return SeroniResponse.html(rootTemplate(page)).withHeader("Vary", "X-Inertia");
  },
} as const;
