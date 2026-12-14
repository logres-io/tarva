import {
  Current,
  Datastar,
  SeroniResponse,
  type HealthProbe,
  type Router,
  type SeroniRequest,
} from "@seroni/core";
import type { QueueDriver, Tracer } from "@seroni/async";
import { UiAssets } from "./assets.js";
import { html, type SafeHtml } from "./html.js";
import { Kit } from "./kit.js";
import { ClientTheme } from "./theme.js";

export interface SeroniDashboardOptions {
  readonly prefix?: string;
  readonly title?: string;
  readonly runtimeName?: string;
  readonly healthProbes?: Record<string, HealthProbe>;
  readonly queue?: QueueDriver;
  readonly tracer?: Tracer;
}

/**
 * Built-in Horizon + Telescope operational dashboard rendered with `@seroni/ui` +
 * Datastar 1.0.5 SSE. Shows live runtime memory/RSS, health probes, compiled routes,
 * failed queue jobs (with live Retry / Flush buttons), and OpenTelemetry trace spans.
 */
export class SeroniDashboard {
  private readonly prefix: string;
  private readonly title: string;
  private readonly runtimeName: string;

  constructor(private readonly opts: SeroniDashboardOptions = {}) {
    this.prefix = opts.prefix ?? "/_seroni";
    this.title = opts.title ?? "Seroni Dashboard";
    const isBun = typeof (globalThis as Record<string, unknown>)["Bun"] !== "undefined";
    this.runtimeName = opts.runtimeName ?? (isBun ? "Bun" : "Node.js");
  }

  mount(router: Router): void {
    UiAssets.mount(router);
    const p = this.prefix;

    router.get(p, async (req) => this.renderOverview(req));
    router.get(`${p}/routes`, (req) => this.renderRoutes(req));
    router.get(`${p}/jobs`, async (req) => this.renderJobs(req));
    router.get(`${p}/traces`, (req) => this.renderTraces(req));

    // Datastar 1.0.5 live SSE telemetry refresh
    router.get(`${p}/live`, (req) =>
      Datastar.stream(req, async (sse) => {
        const panel = await this.buildMetricsPanel();
        await sse.patchElements(panel.value);
      }),
    );

    // Failed job actions via Datastar POST
    router.post(`${p}/jobs/{id}/retry`, async (req) => {
      const id = req.param("id") ?? "";
      if (this.opts.queue) {
        await this.opts.queue.retryFailed(id);
      }
      if (Datastar.isDatastarRequest(req)) {
        return Datastar.stream(req, async (sse) => {
          const panel = await this.buildJobsPanel();
          await sse.patchElements(panel.value);
        });
      }
      return SeroniResponse.redirect(`${p}/jobs`, 303);
    });

    router.post(`${p}/jobs/flush`, async (req) => {
      if (this.opts.queue) {
        await this.opts.queue.flushFailed();
      }
      if (Datastar.isDatastarRequest(req)) {
        return Datastar.stream(req, async (sse) => {
          const panel = await this.buildJobsPanel();
          await sse.patchElements(panel.value);
        });
      }
      return SeroniResponse.redirect(`${p}/jobs`, 303);
    });
  }

  private nav(active: string) {
    const p = this.prefix;
    return [
      { label: "Overview", href: p, active: active === "overview", icon: "activity" },
      { label: "Routes", href: `${p}/routes`, active: active === "routes", icon: "route" },
      { label: "Failed Jobs", href: `${p}/jobs`, active: active === "jobs", icon: "inbox" },
      { label: "Traces", href: `${p}/traces`, active: active === "traces", icon: "radar" },
    ];
  }

  private async buildMetricsPanel(): Promise<SafeHtml> {
    const mem = process.memoryUsage();
    const rssMb = (mem.rss / 1024 / 1024).toFixed(1);
    const heapMb = (mem.heapUsed / 1024 / 1024).toFixed(1);
    const routeCount = Current.hasApp() ? Current.app().routes().routes().length : 0;
    const failedCount = this.opts.queue ? (await this.opts.queue.failedJobs()).length : 0;
    const probeResults: Array<{ name: string; healthy: boolean; detail: string }> = [];
    if (this.opts.healthProbes) {
      for (const [name, fn] of Object.entries(this.opts.healthProbes)) {
        try {
          await fn();
          probeResults.push({ name, healthy: true, detail: "ok" });
        } catch (err) {
          probeResults.push({
            name,
            healthy: false,
            detail: err instanceof Error ? err.message : String(err),
          });
        }
      }
    }

    return html`<div id="seroni-metrics">
  <div style="display:grid;grid-template-columns:repeat(auto-fit,minmax(180px,1fr));gap:1rem;margin-bottom:1.25rem;">
    ${Kit.statCard({ label: "Runtime", value: this.runtimeName, hint: `PID ${process.pid}` })}
    ${Kit.statCard({ label: "Memory (RSS / Heap)", value: `${rssMb} MB`, hint: `Heap ${heapMb} MB` })}
    ${Kit.statCard({ label: "Compiled Routes", value: routeCount })}
    ${Kit.statCard({ label: "Failed Jobs", value: failedCount })}
  </div>
  ${
    probeResults.length > 0
      ? Kit.card({
          title: "Health Probes",
          body: Kit.table(
            ["Probe", "Status", "Detail"],
            probeResults.map((c) => [
              c.name,
              Kit.badge(c.healthy ? "healthy" : "unhealthy", c.healthy ? "success" : "danger"),
              c.detail,
            ]),
          ),
        })
      : ""
  }
</div>`;
  }

  private async renderOverview(req: SeroniRequest): Promise<SeroniResponse> {
    const panel = await this.buildMetricsPanel();
    const body = Kit.appShell({
      brand: this.title,
      subtitle: `${this.runtimeName} Operations`,
      nav: this.nav("overview"),
      content: html`<div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:1rem;">
        <h1 style="margin:0;font-size:1.35rem;">System Overview</h1>
        ${Kit.button({ label: "Refresh Live", datastarOnClick: `@get('${this.prefix}/live')` })}
      </div>
      ${panel}`,
    });
    return Kit.page({
      title: `${this.title} — Overview`,
      themeClass: ClientTheme.htmlClass(ClientTheme.resolve(req)),
      body,
    });
  }

  private renderRoutes(req: SeroniRequest): SeroniResponse {
    const routes = Current.hasApp() ? Current.app().routes().routes() : [];
    const body = Kit.appShell({
      brand: this.title,
      subtitle: `${this.runtimeName} Operations`,
      nav: this.nav("routes"),
      content: Kit.card({
        title: `Compiled Routes (${routes.length})`,
        body: Kit.table(
          ["Methods", "URI", "Name", "Middleware"],
          routes.map((r) => [
            Kit.badge(r.methods.join(", "), "info"),
            html`<code>${r.uri}</code>`,
            r.name ?? "",
            r.middlewareNames.join(", "),
          ]),
        ),
      }),
    });
    return Kit.page({
      title: `${this.title} — Routes`,
      themeClass: ClientTheme.htmlClass(ClientTheme.resolve(req)),
      body,
    });
  }

  private async buildJobsPanel(): Promise<SafeHtml> {
    const failed = this.opts.queue ? await this.opts.queue.failedJobs() : [];
    return Kit.card({
      id: "seroni-failed-jobs",
      title: `Failed Queue Jobs (${failed.length})`,
      actions:
        failed.length > 0
          ? Kit.button({
              label: "Flush All",
              variant: "danger",
              datastarOnClick: `@post('${this.prefix}/jobs/flush')`,
            })
          : undefined,
      body:
        failed.length === 0
          ? html`<p style="color:var(--muted-foreground);">No failed jobs recorded.</p>`
          : Kit.table(
              ["Job", "Queue", "Error", "Failed At", "Actions"],
              failed.map((j) => [
                j.jobName,
                Kit.badge(j.queue),
                j.error,
                j.failedAt,
                Kit.button({
                  label: "Retry",
                  variant: "secondary",
                  datastarOnClick: `@post('${this.prefix}/jobs/${j.id}/retry')`,
                }),
              ]),
            ),
    });
  }

  private async renderJobs(req: SeroniRequest): Promise<SeroniResponse> {
    const panel = await this.buildJobsPanel();
    const body = Kit.appShell({
      brand: this.title,
      subtitle: `${this.runtimeName} Operations`,
      nav: this.nav("jobs"),
      content: panel,
    });
    return Kit.page({
      title: `${this.title} — Failed Jobs`,
      themeClass: ClientTheme.htmlClass(ClientTheme.resolve(req)),
      body,
    });
  }

  private renderTraces(req: SeroniRequest): SeroniResponse {
    const spans = this.opts.tracer ? [...this.opts.tracer.spans].reverse() : [];
    const body = Kit.appShell({
      brand: this.title,
      subtitle: `${this.runtimeName} Operations`,
      nav: this.nav("traces"),
      content: Kit.card({
        title: `Recent OpenTelemetry Spans (${spans.length})`,
        body:
          spans.length === 0
            ? html`<p style="color:var(--muted-foreground);">No traces recorded yet.</p>`
            : Kit.table(
                ["Operation", "Trace ID", "Duration", "Status"],
                spans.map((s) => [
                  s.name,
                  html`<code>${s.traceId.slice(0, 12)}…</code>`,
                  `${s.durationMs} ms`,
                  Kit.badge(s.status, s.status === "ok" ? "success" : "danger"),
                ]),
              ),
      }),
    });
    return Kit.page({
      title: `${this.title} — Traces`,
      themeClass: ClientTheme.htmlClass(ClientTheme.resolve(req)),
      body,
    });
  }
}
