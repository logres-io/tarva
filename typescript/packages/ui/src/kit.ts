import { SeroniResponse } from "@seroni/core";
import { UiAssets, ViewCsp } from "./assets.js";
import { cx, html, rawHtml, type HtmlPart, type SafeHtml } from "./html.js";
import type { ThemeValues } from "./theme.js";

export interface DocumentOptions {
  readonly title: string;
  readonly lang?: string;
  readonly themeClass?: string;
  readonly themeOverrides?: ThemeValues;
  readonly body: HtmlPart;
}

export interface NavItem {
  readonly label: string;
  readonly href: string;
  readonly active?: boolean;
  readonly icon?: string;
}

export interface AppShellOptions {
  readonly brand: string;
  readonly subtitle?: string;
  readonly nav: readonly NavItem[];
  readonly content: HtmlPart;
  readonly footer?: HtmlPart;
}

export const Kit = {
  document(opts: DocumentOptions): SafeHtml {
    const themeCss = opts.themeOverrides?.toCss() ?? "";
    return html`<!doctype html>
<html lang="${opts.lang ?? "en"}" class="${opts.themeClass ?? ""}">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>${opts.title}</title>
  <link rel="stylesheet" href="${UiAssets.url("kit.css")}" />
  ${themeCss ? html`<style>${rawHtml(themeCss)}</style>` : ""}
  <script type="module" src="${UiAssets.url("datastar.js")}"></script>
</head>
<body class="bg-background text-foreground antialiased">
  ${opts.body}
</body>
</html>`;
  },

  page(opts: DocumentOptions, status = 200): SeroniResponse {
    return ViewCsp.apply(SeroniResponse.html(Kit.document(opts).value, status));
  },

  icon(name: string, className = "fc-icon"): SafeHtml {
    return html`<svg class="${className}" width="16" height="16" aria-hidden="true"><use href="${UiAssets.url("lucide-sprite.svg")}#${name}"></use></svg>`;
  },

  appShell(opts: AppShellOptions): SafeHtml {
    return html`<div class="fc-shell" style="display:flex;min-height:100vh;">
  <aside class="fc-sidebar" style="width:240px;padding:1.25rem;border-right:1px solid var(--border);">
    <div style="margin-bottom:1.5rem;">
      <div style="font-weight:700;font-size:1.05rem;">${opts.brand}</div>
      ${opts.subtitle ? html`<div style="font-size:0.8rem;color:var(--muted-foreground);">${opts.subtitle}</div>` : ""}
    </div>
    <nav aria-label="Main" style="display:flex;flex-direction:column;gap:0.25rem;">
      ${opts.nav.map(
        (item) => html`<a href="${item.href}" class="${cx("fc-nav-item", item.active && "fc-nav-active")}" style="display:flex;align-items:center;gap:0.5rem;padding:0.5rem 0.75rem;border-radius:0.375rem;text-decoration:none;${item.active ? "font-weight:600;background:var(--subtle);" : ""}">
        ${item.icon ? Kit.icon(item.icon) : ""}
        <span>${item.label}</span>
      </a>`,
      )}
    </nav>
    ${opts.footer ? html`<div style="margin-top:auto;padding-top:1.5rem;">${opts.footer}</div>` : ""}
  </aside>
  <main style="flex:1;padding:1.5rem 2rem;max-width:1200px;">
    ${opts.content}
  </main>
</div>`;
  },

  card(opts: { id?: string; title?: string; subtitle?: string; body: HtmlPart; actions?: HtmlPart }): SafeHtml {
    return html`<section ${opts.id ? html`id="${opts.id}"` : ""} class="fc-card" style="background:var(--card);border:1px solid var(--border);border-radius:0.5rem;padding:1.25rem;margin-bottom:1rem;">
  ${
    opts.title || opts.actions
      ? html`<header style="display:flex;justify-content:space-between;align-items:center;margin-bottom:0.75rem;">
          <div>
            ${opts.title ? html`<h2 style="margin:0;font-size:1rem;font-weight:600;">${opts.title}</h2>` : ""}
            ${opts.subtitle ? html`<p style="margin:0.25rem 0 0;font-size:0.85rem;color:var(--muted-foreground);">${opts.subtitle}</p>` : ""}
          </div>
          ${opts.actions ? html`<div>${opts.actions}</div>` : ""}
        </header>`
      : ""
  }
  <div>${opts.body}</div>
</section>`;
  },

  statCard(opts: { label: string; value: string | number; hint?: string }): SafeHtml {
    return html`<div class="fc-stat" style="background:var(--card);border:1px solid var(--border);border-radius:0.5rem;padding:1rem;">
  <div style="font-size:0.8rem;color:var(--muted-foreground);">${opts.label}</div>
  <div style="font-size:1.5rem;font-weight:700;margin-top:0.25rem;">${opts.value}</div>
  ${opts.hint ? html`<div style="font-size:0.75rem;color:var(--muted-foreground);margin-top:0.25rem;">${opts.hint}</div>` : ""}
</div>`;
  },

  badge(label: string, tone: "neutral" | "success" | "warning" | "danger" | "info" = "neutral"): SafeHtml {
    return html`<span class="${cx("fc-badge", `fc-badge-${tone}`)}" style="display:inline-flex;align-items:center;padding:0.15rem 0.5rem;border-radius:999px;font-size:0.75rem;font-weight:600;border:1px solid var(--border);">${label}</span>`;
  },

  button(opts: {
    label: string;
    variant?: "primary" | "secondary" | "danger";
    type?: "button" | "submit";
    datastarOnClick?: string;
  }): SafeHtml {
    const variant = opts.variant ?? "primary";
    return html`<button type="${opts.type ?? "button"}" class="${cx("fc-btn", `fc-btn-${variant}`)}" ${opts.datastarOnClick ? html`data-on:click="${opts.datastarOnClick}"` : ""}>${opts.label}</button>`;
  },

  alert(opts: { title: string; message: string; tone?: "info" | "success" | "warning" | "danger" }): SafeHtml {
    return html`<div role="alert" class="${cx("fc-alert", `fc-alert-${opts.tone ?? "info"}`)}" style="padding:0.75rem 1rem;border-radius:0.5rem;border:1px solid var(--border);margin-bottom:1rem;">
  <strong>${opts.title}</strong>
  <div style="font-size:0.9rem;margin-top:0.2rem;">${opts.message}</div>
</div>`;
  },

  table(headers: readonly string[], rows: readonly (readonly HtmlPart[])[]): SafeHtml {
    return html`<table class="fc-table" style="width:100%;border-collapse:collapse;font-size:0.9rem;">
  <thead>
    <tr>${headers.map((h) => html`<th style="text-align:left;padding:0.5rem 0.75rem;border-bottom:1px solid var(--border);">${h}</th>`)}</tr>
  </thead>
  <tbody>
    ${rows.map(
      (row) =>
        html`<tr>${row.map((cell) => html`<td style="padding:0.5rem 0.75rem;border-bottom:1px solid var(--border);">${cell}</td>`)}</tr>`,
    )}
  </tbody>
</table>`;
  },
} as const;
