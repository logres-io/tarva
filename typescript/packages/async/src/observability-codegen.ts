import { randomBytes } from "node:crypto";
import { Context, Current, type CompiledRoute, type Middleware, type RouteTable } from "@tarvajs/core";

export type SpanKind = "INTERNAL" | "SERVER" | "CLIENT" | "PRODUCER" | "CONSUMER";

export interface TraceSpan {
  readonly traceId: string;
  readonly spanId: string;
  readonly parentSpanId?: string;
  readonly name: string;
  readonly kind?: SpanKind;
  readonly startMs: number;
  readonly durationMs: number;
  readonly status: "ok" | "error";
  readonly statusMessage?: string;
  readonly attributes: Record<string, unknown>;
}

export interface SpanExporter {
  export(spans: readonly TraceSpan[]): void | Promise<unknown>;
}

const OTLP_SPAN_KIND: Record<SpanKind, number> = {
  INTERNAL: 1,
  SERVER: 2,
  CLIENT: 3,
  PRODUCER: 4,
  CONSUMER: 5,
};

function encodeOtlpAttributes(
  attrs: Record<string, unknown>,
): Array<{ readonly key: string; readonly value: Record<string, unknown> }> {
  const out: Array<{ readonly key: string; readonly value: Record<string, unknown> }> = [];
  for (const [key, val] of Object.entries(attrs)) {
    if (val === undefined || val === null) continue;
    if (typeof val === "boolean") {
      out.push({ key, value: { boolValue: val } });
    } else if (typeof val === "number") {
      if (Number.isInteger(val)) {
        out.push({ key, value: { intValue: String(val) } });
      } else {
        out.push({ key, value: { doubleValue: val } });
      }
    } else {
      out.push({ key, value: { stringValue: String(val) } });
    }
  }
  return out;
}

export interface OtlpHttpSpanExporterOptions {
  readonly serviceName: string;
  readonly endpoint: string;
  readonly headers?: Record<string, string>;
  readonly timeoutMs?: number;
  readonly scopeName?: string;
  readonly fetchImpl?: typeof fetch;
}

/**
 * Exports `TraceSpan` records in OpenTelemetry OTLP/HTTP v1 JSON format (`POST <endpoint>/v1/traces`)
 * via `fetch` (works identically on Bun and Node.js).
 */
export class OtlpHttpSpanExporter implements SpanExporter {
  readonly endpoint: string;
  private readonly serviceName: string;
  private readonly headers: Record<string, string>;
  private readonly timeoutMs: number;
  private readonly scopeName: string;
  private readonly fetchFn: typeof fetch;

  constructor(options: OtlpHttpSpanExporterOptions) {
    this.serviceName = options.serviceName;
    const base = options.endpoint.replace(/\/+$/, "");
    this.endpoint = base.endsWith("/v1/traces") ? base : `${base}/v1/traces`;
    this.headers = { ...(options.headers ?? {}) };
    this.timeoutMs = options.timeoutMs ?? 5_000;
    this.scopeName = options.scopeName ?? "@tarvajs/async";
    this.fetchFn = options.fetchImpl ?? globalThis.fetch.bind(globalThis);
  }

  /** Builds the OTLP/HTTP v1 JSON `ExportTraceServiceRequest` payload. */
  buildPayload(spans: readonly TraceSpan[]): Record<string, unknown> {
    const otlpSpans = spans.map((s) => {
      const startNanos = BigInt(Math.round(s.startMs)) * 1_000_000n;
      const durNanos = BigInt(Math.max(0, Math.round(s.durationMs * 1_000_000)));
      const endNanos = startNanos + durNanos;
      const item: Record<string, unknown> = {
        traceId: s.traceId,
        spanId: s.spanId,
        ...(s.parentSpanId ? { parentSpanId: s.parentSpanId } : {}),
        name: s.name,
        kind: OTLP_SPAN_KIND[s.kind ?? "INTERNAL"],
        startTimeUnixNano: startNanos.toString(),
        endTimeUnixNano: endNanos.toString(),
        status: {
          code: s.status === "error" ? 2 : 1,
          ...(s.statusMessage ? { message: s.statusMessage } : {}),
        },
      };
      const attrs = encodeOtlpAttributes(s.attributes);
      if (attrs.length > 0) {
        item["attributes"] = attrs;
      }
      return item;
    });

    return {
      resourceSpans: [
        {
          resource: {
            attributes: encodeOtlpAttributes({ "service.name": this.serviceName }),
          },
          scopeSpans: [
            {
              scope: { name: this.scopeName },
              spans: otlpSpans,
            },
          ],
        },
      ],
    };
  }

  /** POSTs `spans` as OTLP/HTTP v1 JSON. Returns `true` on 2xx success, `false` on rejection/error. */
  async export(spans: readonly TraceSpan[]): Promise<boolean> {
    if (spans.length === 0) return true;
    const payload = this.buildPayload(spans);
    const ac = new AbortController();
    const timer = setTimeout(() => ac.abort(), Math.max(1, this.timeoutMs));
    timer.unref?.();
    try {
      const res = await this.fetchFn(this.endpoint, {
        method: "POST",
        headers: {
          "content-type": "application/json",
          ...this.headers,
        },
        body: JSON.stringify(payload),
        signal: ac.signal,
      });
      if (!res.ok) {
        if (Current.hasApp()) {
          Current.app().logger.warn("OTLP span export rejected", {
            endpoint: this.endpoint,
            status: res.status,
          });
        }
        return false;
      }
      return true;
    } catch (err) {
      if (Current.hasApp()) {
        Current.app().logger.warn("OTLP span export failed", {
          endpoint: this.endpoint,
          error: err instanceof Error ? err.message : String(err),
        });
      }
      return false;
    } finally {
      clearTimeout(timer);
    }
  }
}

/**
 * Lightweight W3C `traceparent` OpenTelemetry-compatible tracer.
 * Parses incoming `traceparent`, propagates trace/span IDs into `Context`, records spans,
 * and optionally exports spans via a configured `SpanExporter`.
 */
export class Tracer {
  readonly spans: TraceSpan[] = [];
  private readonly pendingExport: TraceSpan[] = [];

  constructor(private readonly exporter?: SpanExporter) {}

  record(span: TraceSpan): void {
    this.spans.push(span);
    if (this.spans.length > 500) {
      this.spans.shift();
    }
    if (this.exporter) {
      this.pendingExport.push(span);
    }
  }

  /** Flushes all unexported spans to the configured `SpanExporter` (or an explicit exporter). */
  async flush(exporter: SpanExporter | undefined = this.exporter): Promise<void> {
    if (!exporter) return;
    const batch = this.exporter ? this.pendingExport.splice(0) : [...this.spans];
    if (batch.length === 0) return;
    await exporter.export(batch);
  }

  middleware(): Middleware {
    return tracingMiddleware(this);
  }
}

/**
 * Standalone W3C `traceparent` tracing middleware: parses incoming `traceparent`, starts a
 * `SERVER` span, attaches `trace_id` and `span_id` to `Context`, sets outgoing `traceparent`
 * header on the response, and records the span on `tracer`.
 */
export function tracingMiddleware(tracer: Tracer): Middleware {
  return async (req, next) => {
    const incoming = req.header("traceparent");
    const parsed = incoming ? parseTraceparent(incoming) : undefined;
    const traceId = parsed?.traceId ?? randomBytes(16).toString("hex");
    const parentSpanId = parsed?.spanId;
    const spanId = randomBytes(8).toString("hex");

    Context.add("trace_id", traceId);
    Context.add("span_id", spanId);
    const startWallMs = Current.hasApp() ? Current.app().clock.now().getTime() : Date.now();
    const start = performance.now();
    let status: "ok" | "error" = "ok";
    let statusMessage: string | undefined;
    let httpStatus: number | undefined;
    try {
      const res = await next(req);
      httpStatus = res.status;
      if (res.status >= 500) status = "error";
      return res.withHeader("traceparent", `00-${traceId}-${spanId}-01`);
    } catch (err) {
      status = "error";
      statusMessage = err instanceof Error ? err.message : String(err);
      throw err;
    } finally {
      tracer.record({
        traceId,
        spanId,
        parentSpanId,
        name: `${req.method} ${req.path}`,
        kind: "SERVER",
        startMs: startWallMs,
        durationMs: Number((performance.now() - start).toFixed(3)),
        status,
        ...(statusMessage ? { statusMessage } : {}),
        attributes: {
          "http.method": req.method,
          "http.target": req.path,
          ...(httpStatus !== undefined ? { "http.status_code": httpStatus } : {}),
        },
      });
    }
  };
}

function parseTraceparent(header: string): { traceId: string; spanId: string } | undefined {
  const m = /^00-([0-9a-f]{32})-([0-9a-f]{16})-[0-9a-f]{2}$/i.exec(header.trim());
  if (!m) return undefined;
  return { traceId: m[1]!.toLowerCase(), spanId: m[2]!.toLowerCase() };
}

/**
 * Generates typed TypeScript route URL helpers (Laravel Wayfinder parity) from a
 * compiled Tarva `RouteTable`.
 */
export const WayfinderGenerator = {
  generate(routes: RouteTable): string {
    const named = routes.routes().filter((r): r is CompiledRoute & { name: string } => Boolean(r.name));
    const lines: string[] = [
      "// Auto-generated by Tarva Wayfinder — do not edit manually.",
      "export const routes = {",
    ];
    for (const r of named) {
      const fnName = r.name.replace(/[^a-zA-Z0-9_]+(.)/g, (_m, ch: string) => ch.toUpperCase());
      const method = r.methods[0] ?? "GET";
      if (r.paramNames.length === 0) {
        lines.push(`  ${fnName}: () => ({ method: "${method}" as const, url: "${r.uri}" }),`);
      } else {
        const paramType = `{ ${r.paramNames.map((p) => `${p}: string | number`).join("; ")} }`;
        let expr = r.uri;
        for (const p of r.paramNames) {
          expr = expr.replace(`{${p}}`, `\${encodeURIComponent(String(params.${p}))}`);
        }
        lines.push(
          `  ${fnName}: (params: ${paramType}) => ({ method: "${method}" as const, url: \`${expr}\` }),`,
        );
      }
    }
    lines.push("} as const;");
    return lines.join("\n") + "\n";
  },
} as const;

export interface OpenApiSpec {
  readonly openapi: "3.1.0";
  readonly info: { readonly title: string; readonly version: string };
  readonly paths: Record<string, Record<string, unknown>>;
}

/** Generates an OpenAPI 3.1.0 JSON specification from a compiled Tarva `RouteTable`. */
export const OpenApiGenerator = {
  generate(routes: RouteTable, info: { title: string; version: string }): OpenApiSpec {
    const paths: Record<string, Record<string, unknown>> = {};
    for (const r of routes.routes()) {
      let item = paths[r.uri];
      if (!item) {
        item = {};
        paths[r.uri] = item;
      }
      for (const m of r.methods) {
        if (m === "HEAD") continue;
        item[m.toLowerCase()] = {
          operationId: r.name ?? `${m.toLowerCase()}_${r.uri.replace(/[^a-zA-Z0-9]+/g, "_")}`,
          parameters: r.paramNames.map((p) => ({
            name: p,
            in: "path",
            required: true,
            schema: { type: "string" },
          })),
          responses: {
            "200": { description: "OK" },
          },
        };
      }
    }
    return { openapi: "3.1.0", info, paths };
  },
} as const;
