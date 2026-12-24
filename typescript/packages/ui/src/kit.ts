import { TarvaResponse } from "@tarvajs/core";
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

/**
 * Exact `kit.css` Tailwind utility classes matching Tarva Java's `dev.tarva.ui.kit.Classes`
 * so Java 27 and TypeScript apps render pixel-identical components on the same `kit.css`.
 */
export const KitClasses = {
  INPUT:
    "h-9 w-full min-w-0 rounded-lg border border-input bg-card px-3 text-sm transition-colors outline-none placeholder:text-muted-foreground focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 disabled:pointer-events-none disabled:opacity-50",
  TEXTAREA:
    "min-h-16 w-full rounded-lg border border-input bg-card px-3 py-2 text-sm transition-colors outline-none placeholder:text-muted-foreground focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 disabled:pointer-events-none disabled:opacity-50",
  BUTTON_BASE:
    "inline-flex items-center justify-center border font-medium text-sm transition-colors cursor-pointer select-none outline-none focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 disabled:pointer-events-none disabled:opacity-50",
  BUTTON_VARIANTS: {
    primary:
      "border-transparent bg-primary text-primary-foreground shadow-xs hover:bg-primary/90 active:bg-primary/80",
    secondary:
      "border-transparent bg-foreground/5 text-foreground shadow-xs hover:bg-foreground/10 active:bg-foreground/15",
    outline:
      "border-border text-foreground hover:bg-foreground/5 active:bg-foreground/10",
    ghost:
      "border-transparent text-foreground hover:bg-foreground/5 active:bg-foreground/10",
    danger:
      "border-destructive text-destructive hover:bg-destructive/5 active:bg-destructive/10",
    destructive:
      "border-transparent bg-destructive text-destructive-foreground shadow-xs hover:bg-destructive/90 active:bg-destructive/80",
    "destructive-outline":
      "border-destructive text-destructive hover:bg-destructive/5 active:bg-destructive/10",
  },
  BUTTON_SIZES: {
    sm: "h-8 gap-1.5 rounded-md px-3",
    md: "h-9 gap-2 rounded-lg px-4",
    lg: "h-10 gap-2 rounded-lg px-5",
  },
  BADGE_BASE:
    "inline-flex items-center gap-1 rounded-full border px-2.5 py-0.5 text-xs font-medium whitespace-nowrap",
  BADGE_VARIANTS: {
    primary: "border-transparent bg-tag-primary text-tag-primary-foreground",
    secondary: "border-transparent bg-foreground/5 text-foreground",
    neutral: "border-transparent bg-foreground/5 text-foreground",
    outline: "border-border text-foreground",
    danger: "border-transparent bg-tag-danger text-tag-danger-foreground",
    destructive: "border-transparent bg-tag-danger text-tag-danger-foreground",
    success: "border-transparent bg-tag-success text-tag-success-foreground",
    info: "border-transparent bg-tag-info text-tag-info-foreground",
    warning: "border-transparent bg-tag-warn text-tag-warn-foreground",
  },
  ALERT_VARIANTS: {
    info: "border-border text-foreground",
    neutral: "border-border text-foreground",
    success: "border-success text-success",
    warning: "border-warning/50 text-warning",
    danger: "border-destructive/50 text-destructive",
    destructive: "border-destructive/50 text-destructive",
  },
} as const;

export type BadgeTone = keyof typeof KitClasses.BADGE_VARIANTS;
export type ButtonVariant = keyof typeof KitClasses.BUTTON_VARIANTS;
export type ButtonSize = keyof typeof KitClasses.BUTTON_SIZES;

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

  page(opts: DocumentOptions, status = 200): TarvaResponse {
    return ViewCsp.apply(TarvaResponse.html(Kit.document(opts).value, status));
  },

  icon(name: string, className = "size-4 shrink-0"): SafeHtml {
    return html`<svg class="${className}" width="16" height="16" aria-hidden="true"><use href="${UiAssets.url("lucide-sprite.svg")}#i-${name}"></use></svg>`;
  },

  // ---- Zero-Node layout primitives (identical to Tarva Java's Kit) ----

  container(opts: { maxWidth?: string; signals?: string; body: HtmlPart }): SafeHtml {
    const maxW = opts.maxWidth ?? "48rem";
    return html`<div style="max-width:${maxW};margin:0 auto;padding:2rem 1rem;" ${opts.signals ? html`data-signals="${opts.signals}"` : ""}>${opts.body}</div>`;
  },

  stack(gap: string, body: HtmlPart): SafeHtml {
    return html`<div style="display:flex;flex-direction:column;gap:${gap};">${body}</div>`;
  },

  row(opts: { gap?: string; justify?: string; body: HtmlPart }): SafeHtml {
    return html`<div style="display:flex;flex-wrap:wrap;align-items:center;justify-content:${opts.justify ?? "flex-start"};gap:${opts.gap ?? "0.5rem"};">${opts.body}</div>`;
  },

  grid(columns: number, gap: string, body: HtmlPart): SafeHtml {
    const cols = Math.max(1, columns);
    return html`<div style="display:grid;grid-template-columns:repeat(${cols},minmax(0,1fr));gap:${gap};">${body}</div>`;
  },

  // ---- Core components styled with exact kit.css tokens & classes ----

  appShell(opts: AppShellOptions): SafeHtml {
    return html`<div style="display:flex;min-height:100vh;">
  <aside style="width:240px;padding:1.25rem;border-right:1px solid var(--border);background:var(--card);">
    <div style="margin-bottom:1.5rem;">
      <div style="font-weight:700;font-size:1.05rem;">${opts.brand}</div>
      ${opts.subtitle ? html`<div style="font-size:0.8rem;color:var(--muted-foreground);">${opts.subtitle}</div>` : ""}
    </div>
    <nav aria-label="Main" style="display:flex;flex-direction:column;gap:0.25rem;">
      ${opts.nav.map(
        (item) => html`<a href="${item.href}" style="display:flex;align-items:center;gap:0.5rem;padding:0.5rem 0.75rem;border-radius:0.5rem;text-decoration:none;color:var(--foreground);${item.active ? "font-weight:600;background:var(--accent);" : ""}">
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

  pageHeader(opts: { title: string; subtitle?: string; badges?: HtmlPart; actions?: HtmlPart }): SafeHtml {
    return html`<header style="display:flex;flex-wrap:wrap;align-items:center;justify-content:space-between;gap:0.75rem;">
  <div>
    ${opts.badges ? html`<div style="display:flex;flex-wrap:wrap;gap:0.4rem;margin-bottom:0.5rem;">${opts.badges}</div>` : ""}
    <h1 style="margin:0;font-size:1.5rem;font-weight:700;">${opts.title}</h1>
    ${opts.subtitle ? html`<p style="margin:0.25rem 0 0;font-size:0.875rem;color:var(--muted-foreground);">${opts.subtitle}</p>` : ""}
  </div>
  ${opts.actions ? html`<div>${opts.actions}</div>` : ""}
</header>`;
  },

  card(opts: { id?: string; title?: string; subtitle?: string; body: HtmlPart; actions?: HtmlPart }): SafeHtml {
    return html`<section ${opts.id ? html`id="${opts.id}"` : ""} class="rounded-xl border border-border bg-card shadow-xs" style="padding:1.25rem;">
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
    return html`<div class="rounded-xl border border-border bg-card shadow-xs" style="padding:1rem;">
  <div style="font-size:0.8rem;color:var(--muted-foreground);">${opts.label}</div>
  <div style="font-size:1.5rem;font-weight:700;margin-top:0.25rem;">${opts.value}</div>
  ${opts.hint ? html`<div style="font-size:0.75rem;color:var(--muted-foreground);margin-top:0.25rem;">${opts.hint}</div>` : ""}
</div>`;
  },

  badge(label: string, tone: BadgeTone = "neutral"): SafeHtml {
    return html`<span class="${cx(KitClasses.BADGE_BASE, KitClasses.BADGE_VARIANTS[tone])}">${label}</span>`;
  },

  button(opts: {
    label: string;
    variant?: ButtonVariant;
    size?: ButtonSize;
    type?: "button" | "submit";
    disabled?: boolean;
    datastarOnClick?: string;
  }): SafeHtml {
    const variant = opts.variant ?? "primary";
    const size = opts.size ?? "md";
    return html`<button
      type="${opts.type ?? "button"}"
      class="${cx(KitClasses.BUTTON_BASE, KitClasses.BUTTON_VARIANTS[variant], KitClasses.BUTTON_SIZES[size])}"
      ${opts.disabled ? html`disabled` : ""}
      ${opts.datastarOnClick ? html`data-on:click="${opts.datastarOnClick}"` : ""}
    >${opts.label}</button>`;
  },

  input(opts: {
    name: string;
    type?: string;
    value?: string;
    placeholder?: string;
    bindSignal?: string;
    required?: boolean;
    style?: string;
  }): SafeHtml {
    return html`<input
      type="${opts.type ?? "text"}"
      name="${opts.name}"
      class="${KitClasses.INPUT}"
      ${opts.value !== undefined ? html`value="${opts.value}"` : ""}
      ${opts.placeholder ? html`placeholder="${opts.placeholder}"` : ""}
      ${opts.bindSignal ? html`data-bind:${opts.bindSignal}` : ""}
      ${opts.required ? html`required` : ""}
      ${opts.style ? html`style="${opts.style}"` : ""}
    />`;
  },

  textarea(opts: {
    name: string;
    value?: string;
    placeholder?: string;
    rows?: number;
    bindSignal?: string;
  }): SafeHtml {
    return html`<textarea
      name="${opts.name}"
      rows="${opts.rows ?? 3}"
      class="${KitClasses.TEXTAREA}"
      ${opts.placeholder ? html`placeholder="${opts.placeholder}"` : ""}
      ${opts.bindSignal ? html`data-bind:${opts.bindSignal}` : ""}
    >${opts.value ?? ""}</textarea>`;
  },

  select(opts: {
    name: string;
    options: readonly { value: string; label: string; selected?: boolean }[];
    bindSignal?: string;
    style?: string;
  }): SafeHtml {
    return html`<select
      name="${opts.name}"
      class="${KitClasses.INPUT}"
      ${opts.bindSignal ? html`data-bind:${opts.bindSignal}` : ""}
      ${opts.style ? html`style="${opts.style}"` : ""}
    >${opts.options.map(
      (o) => html`<option value="${o.value}" ${o.selected ? html`selected` : ""}>${o.label}</option>`,
    )}</select>`;
  },

  checkbox(opts: { name: string; label: string; checked?: boolean; datastarOnChange?: string }): SafeHtml {
    return html`<label style="display:inline-flex;align-items:center;gap:0.5rem;font-size:0.875rem;cursor:pointer;">
  <input type="checkbox" name="${opts.name}" ${opts.checked ? html`checked` : ""} ${opts.datastarOnChange ? html`data-on:change="${opts.datastarOnChange}"` : ""} />
  <span>${opts.label}</span>
</label>`;
  },

  field(opts: { label: string; hint?: string; error?: string; control: HtmlPart }): SafeHtml {
    return html`<div style="display:flex;flex-direction:column;gap:0.35rem;">
  <label style="font-size:0.85rem;font-weight:500;">${opts.label}</label>
  ${opts.control}
  ${opts.hint ? html`<span style="font-size:0.75rem;color:var(--muted-foreground);">${opts.hint}</span>` : ""}
  ${opts.error ? html`<span role="alert" style="font-size:0.75rem;color:var(--destructive);">${opts.error}</span>` : ""}
</div>`;
  },

  alert(opts: { title: string; message: string; tone?: keyof typeof KitClasses.ALERT_VARIANTS }): SafeHtml {
    const tone = opts.tone ?? "info";
    return html`<div role="alert" class="${cx("rounded-lg border bg-card", KitClasses.ALERT_VARIANTS[tone])}" style="padding:0.75rem 1rem;">
  <strong style="font-size:0.875rem;">${opts.title}</strong>
  <div style="font-size:0.85rem;margin-top:0.2rem;">${opts.message}</div>
</div>`;
  },

  emptyState(opts: { title: string; description?: string; action?: HtmlPart }): SafeHtml {
    return html`<div style="padding:2rem 1rem;text-align:center;">
  <div style="font-weight:600;font-size:0.95rem;">${opts.title}</div>
  ${opts.description ? html`<p style="margin:0.3rem 0 0;font-size:0.85rem;color:var(--muted-foreground);">${opts.description}</p>` : ""}
  ${opts.action ? html`<div style="margin-top:0.9rem;">${opts.action}</div>` : ""}
</div>`;
  },

  breadcrumb(items: readonly { label: string; href?: string }[]): SafeHtml {
    return html`<nav aria-label="Breadcrumb" style="display:flex;align-items:center;gap:0.4rem;font-size:0.8rem;color:var(--muted-foreground);">
  ${items.map((item, idx) =>
    html`${idx > 0 ? html`<span>/</span>` : ""}${item.href ? html`<a href="${item.href}" style="color:inherit;text-decoration:underline;">${item.label}</a>` : html`<span style="color:var(--foreground);font-weight:500;">${item.label}</span>`}`,
  )}
</nav>`;
  },

  tabs(items: readonly { label: string; href?: string; datastarOnClick?: string; active?: boolean }[]): SafeHtml {
    return html`<div role="tablist" style="display:flex;gap:0.25rem;border-bottom:1px solid var(--border);padding-bottom:0.4rem;">
  ${items.map(
    (tab) =>
      tab.href
        ? html`<a role="tab" aria-selected="${tab.active ? "true" : "false"}" href="${tab.href}" style="padding:0.4rem 0.75rem;border-radius:0.375rem;font-size:0.85rem;text-decoration:none;${tab.active ? "font-weight:600;background:var(--accent);color:var(--foreground);" : "color:var(--muted-foreground);"}">${tab.label}</a>`
        : html`<button type="button" role="tab" aria-selected="${tab.active ? "true" : "false"}" ${tab.datastarOnClick ? html`data-on:click="${tab.datastarOnClick}"` : ""} style="padding:0.4rem 0.75rem;border-radius:0.375rem;border:none;cursor:pointer;font-size:0.85rem;${tab.active ? "font-weight:600;background:var(--accent);color:var(--foreground);" : "background:transparent;color:var(--muted-foreground);"}">${tab.label}</button>`,
  )}
</div>`;
  },

  progress(percent: number, label?: string): SafeHtml {
    const pct = Math.max(0, Math.min(100, Math.round(percent)));
    return html`<div>
  ${label ? html`<div style="display:flex;justify-content:space-between;font-size:0.8rem;margin-bottom:0.3rem;"><span>${label}</span><span>${pct}%</span></div>` : ""}
  <div role="progressbar" aria-valuenow="${pct}" aria-valuemin="0" aria-valuemax="100" style="height:0.5rem;border-radius:999px;background:var(--muted);overflow:hidden;">
    <div style="height:100%;width:${pct}%;background:var(--primary);border-radius:999px;"></div>
  </div>
</div>`;
  },

  spinner(label = "Loading…"): SafeHtml {
    return html`<span role="status" aria-label="${label}" style="display:inline-flex;align-items:center;gap:0.4rem;font-size:0.85rem;color:var(--muted-foreground);">⏳ ${label}</span>`;
  },

  skeleton(height = "1rem", width = "100%"): SafeHtml {
    return html`<div aria-hidden="true" style="height:${height};width:${width};border-radius:0.375rem;background:var(--muted);"></div>`;
  },

  codeBlock(code: string, lang = "text"): SafeHtml {
    return html`<pre data-lang="${lang}" style="margin:0;padding:0.85rem 1rem;border-radius:0.5rem;border:1px solid var(--border);background:var(--muted);overflow-x:auto;font-family:monospace;font-size:0.82rem;"><code>${code}</code></pre>`;
  },

  dialog(opts: { id: string; title: string; body: HtmlPart; footer?: HtmlPart }): SafeHtml {
    return html`<dialog id="${opts.id}" class="rounded-xl border border-border bg-card shadow-xs" style="padding:1.25rem;max-width:32rem;width:90%;">
  <header style="display:flex;justify-content:space-between;align-items:center;margin-bottom:0.75rem;">
    <h3 style="margin:0;font-size:1rem;font-weight:600;">${opts.title}</h3>
    <form method="dialog" style="margin:0;"><button type="submit" aria-label="Close" style="border:none;background:transparent;cursor:pointer;font-size:1rem;">✕</button></form>
  </header>
  <div>${opts.body}</div>
  ${opts.footer ? html`<footer style="display:flex;justify-content:flex-end;gap:0.5rem;margin-top:1rem;">${opts.footer}</footer>` : ""}
</dialog>`;
  },

  pagination(opts: { currentPage: number; lastPage: number; basePath: string }): SafeHtml {
    const prev = opts.currentPage > 1 ? `${opts.basePath}?page=${opts.currentPage - 1}` : null;
    const next = opts.currentPage < opts.lastPage ? `${opts.basePath}?page=${opts.currentPage + 1}` : null;
    return html`<nav aria-label="Pagination" style="display:flex;align-items:center;justify-content:space-between;gap:0.5rem;font-size:0.85rem;">
  <span style="color:var(--muted-foreground);">Page ${opts.currentPage} of ${opts.lastPage}</span>
  <div style="display:flex;gap:0.4rem;">
    ${prev ? html`<a href="${prev}" class="${cx(KitClasses.BUTTON_BASE, KitClasses.BUTTON_VARIANTS.outline, KitClasses.BUTTON_SIZES.sm)}" style="text-decoration:none;">Previous</a>` : ""}
    ${next ? html`<a href="${next}" class="${cx(KitClasses.BUTTON_BASE, KitClasses.BUTTON_VARIANTS.outline, KitClasses.BUTTON_SIZES.sm)}" style="text-decoration:none;">Next</a>` : ""}
  </div>
</nav>`;
  },

  table(headers: readonly string[], rows: readonly (readonly HtmlPart[])[]): SafeHtml {
    return html`<table style="width:100%;border-collapse:collapse;font-size:0.875rem;">
  <thead>
    <tr>${headers.map((h) => html`<th style="text-align:left;padding:0.55rem 0.75rem;border-bottom:1px solid var(--border);font-weight:600;color:var(--muted-foreground);">${h}</th>`)}</tr>
  </thead>
  <tbody>
    ${rows.map(
      (row) =>
        html`<tr>${row.map((cell) => html`<td style="padding:0.55rem 0.75rem;border-bottom:1px solid var(--border);">${cell}</td>`)}</tr>`,
    )}
  </tbody>
</table>`;
  },
} as const;
