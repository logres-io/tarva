---
title: UI Kit, Tracing & Dashboard
lead: Build zero-Node server-rendered interfaces with the 118-component tarva-ui JTE library and @tarvajs/ui, plus built-in W3C traceparent tracing and the live TarvaDashboard operational UI.
---

## The `tarva-ui` Component Library (118 JTE Components)

Tarva ships a complete, design-token-driven server-rendered UI library (`tarva-ui` in Java 27 with 118 precompiled JTE components; `@tarvajs/ui` in TypeScript with matching `kit.css` Tailwind utility classes and XSS-safe `html` templates). Both share the same `kit.css`, vendored Datastar 1.0.5 runtime (`datastar.js`), Lucide SVG icon sprite (`lucide-sprite.svg`), `tokens.json` design tokens, and `en`/`af` localization bundles.

In Java, every component is precompiled into bytecode at build time and exposed as a static factory on `dev.tarva.ui.kit.Kit` taking strongly typed `Props.*` records and lazy `gg.jte.Content` slots:

| Category | Components (`dev.tarva.ui.kit.Kit` / `kit/*.jte`) |
|---|---|
| **Document & Layouts** | `document`, `app_shell`, `app_sidebar`, `page_header`, `breadcrumb`, `nav_link`, `nav_section`, `nav_flyouts`, `user_menu`, `logo`, `card`, `separator`, `tabs`, `tab_list`, `accordion`, `stepper`, `step_body`, `tree`, `tree_items`, `theme_choices` |
| **Forms & Inputs** | `field`, `field_group`, `form_field`, `form_section`, `dirty_form`, `label`, `input`, `textarea`, `select`, `checkbox`, `switch`, `radio_group`, `number_input`, `password_input`, `date_input`, `time_input`, `date_range`, `search_input`, `filter_select`, `autocomplete`, `multi_select`, `search_select`, `pick_list`, `tag_input`, `secret_ref_input`, `file_upload`, `toggle_group`, `calendar`, `button`, `icon_button` |
| **Tables & Data** | `table`, `table_head`, `table_row`, `table_cell`, `data_table`, `sortable_header`, `table_toolbar`, `table_toolbar_form`, `table_toolbar_state`, `row_actions`, `empty_row`, `pagination`, `cursor_pager`, `paginator` |
| **Modals & Overlays** | `dialog`, `alert_dialog`, `confirm_dialog`, `form_dialog`, `form_dialog_error`, `permission_denied_dialog`, `drawer`, `drawer_content`, `sheet`, `dropdown_menu`, `context_menu`, `context_region`, `command_palette`, `hover_card`, `tooltip` |
| **Feedback & Display** | `alert`, `badge`, `tag`, `avatar`, `icon`, `kbd`, `flash_banner`, `flash_message`, `flash_stack`, `empty_state`, `progress`, `spinner`, `skeleton`, `timeline`, `workflow_progress`, `long_run`, `detail_field`, `local_time`, `local_number`, `local_money`, `local_quantity` |
| **Rich Islands & Code** | `code_block`, `code_chips`, `code_editor` (`fc-code-editor.js`), `json_block`, `markdown`, `diagram` (`fc-diagram.js` + `mermaid.min.js`), `chart`, `sparkline` |

### Layouts & `UiViews` (Java) vs `Kit` (TypeScript)

In Java, `UiViews` wraps every page in a full HTML document (with `AppShell`, theme cookies, flash stack, strict CSP, and security headers) on normal browser navigation, and automatically switches to a Datastar SSE morph of `#tarva-page` when `Datastar-Request: true` is present. In TypeScript, `@tarvajs/ui`'s `Kit` provides pixel-identical layout primitives (`document`, `page`, `appShell`, `pageHeader`, `container`, `stack`, `row`, `grid`, `card`, `statCard`) on the same `kit.css`:

:::tabs
```java Java 27
import dev.tarva.ui.UiAssets;
import dev.tarva.ui.UiViews;
import dev.tarva.ui.kit.Kit;
import dev.tarva.ui.kit.Markup;
import dev.tarva.ui.kit.Props;

UiAssets assets = UiAssets.bundled();
UiViews ui = UiViews.builder(assets)
    .titleSuffix(" · Acme Console")
    .shell(req -> new Props.AppShell(
        "/",
        List.of(new Props.NavGroup("Workspace", List.of(
            new Props.NavItem("Projects", "/projects", "folder", req.path().startsWith("/projects")),
            new Props.NavItem("Billing", "/billing", "credit-card", req.path().startsWith("/billing"))))),
        null, 0,
        new Props.ShellUser("Jane Doe", "jane@acme.test", null),
        "1.0.0", "/profile", null, "/logout", null, null,
        new Props.Brand("Acme", null, null, 24)))
    .flash("saved", new Props.FlashMessage("success", "Changes saved", null, false, null))
    .build();

ui.routes(router); // Mounts GET /tarva-ui/{file} (and /tarva-ui/client/theme.css if configured)

router.get("/projects", req -> ui.page(req, "Projects", out -> {
    Kit.pageHeader(new Props.PageHeader("Projects", "Active deployments"), null).writeTo(out);
    Kit.card(new Props.Card("Summary", null, null, null),
        card -> card.writeContent("<p>3 active projects</p>"), null).writeTo(out);
}));
```
```ts TypeScript
import { Kit, UiAssets, html } from "@tarvajs/ui";

UiAssets.mount(router); // Mounts GET /_tarva/ui/{file}

router.get("/projects", () =>
  Kit.page({
    title: "Projects · Acme Console",
    body: Kit.appShell({
      brand: "Acme",
      subtitle: "Workspace",
      nav: [
        { label: "Projects", href: "/projects", icon: "folder", active: true },
        { label: "Billing", href: "/billing", icon: "credit-card" },
      ],
      content: Kit.stack(
        "1rem",
        html`
          ${Kit.pageHeader({
            title: "Projects",
            subtitle: "Active deployments",
            actions: Kit.button({ label: "New Project", datastarOnClick: "@get('/projects/new')" }),
          })}
          ${Kit.grid(
            3,
            "1rem",
            html`
              ${Kit.statCard({ label: "Active", value: 12 })}
              ${Kit.statCard({ label: "Deploys Today", value: 4 })}
              ${Kit.statCard({ label: "Uptime", value: "99.98%" })}
            `,
          )}
        `,
      ),
    }),
  }),
);
```
:::

### Forms, Tables & Modals

Both `tarva-ui` and `@tarvajs/ui` use native HTML `<dialog>` elements (with keyboard `Escape` support and top-layer focus trapping), semantic `<table>` markup, and accessible `<label>` + `role="alert"` error wiring:

:::tabs
```java Java 27
import dev.tarva.ui.kit.Kit;
import dev.tarva.ui.kit.Markup;
import dev.tarva.ui.kit.Props;

// Accessible form field with validation error:
Content nameField = Kit.field(
    new Props.Field("Project Name", "project-name", null, "Shown in navigation",
        errorMsg, "project-name-err", true, null, null),
    Kit.input(new Props.Input("project-name", "name", "text", oldName, "Apollo",
        true, false, errorMsg != null, "project-name-err", null, null)));

// Modal dialog + trigger button using validated Markup.openModal(id):
Content openBtn = Kit.button(
    new Props.Button("danger", "sm", "button", null, false, "trash-2", null,
        Markup.openModal("delete-project-dialog")),
    Markup.text("Delete"));

Content confirm = Kit.confirmDialog(new Props.ConfirmDialog(
    "delete-project-dialog",
    "/projects/42/delete",
    "Delete project?",
    "This action cannot be undone.",
    "Delete",
    "destructive",
    List.of(),
    null));
```
```ts TypeScript
import { Kit, html } from "@tarvajs/ui";

const form = Kit.stack(
  "0.75rem",
  html`
    ${Kit.field({
      label: "Project Name",
      hint: "Shown in navigation",
      error: errors.name,
      control: Kit.input({ name: "name", placeholder: "Apollo", bindSignal: "name", required: true }),
    })}
    ${Kit.field({
      label: "Region",
      control: Kit.select({
        name: "region",
        options: [
          { value: "us-east", label: "US East", selected: true },
          { value: "eu-west", label: "EU West" },
        ],
      }),
    })}
    ${Kit.table(
      ["Name", "Status", "Region"],
      [[html`<strong>Apollo</strong>`, Kit.badge("active", "success"), "us-east"]],
    )}
    ${Kit.dialog({
      id: "confirm-delete",
      title: "Delete project?",
      body: html`<p>This action cannot be undone.</p>`,
      footer: Kit.button({
        label: "Confirm Delete",
        variant: "destructive",
        datastarOnClick: "@post('/projects/42/delete')",
      }),
    })}
  `,
);
```
:::

## Accessibility, Theme Safety & XSS Protection

Security and accessibility are enforced structurally in both packages:

- **Contextual HTML Escaping:** Java JTE runs in `ContentType.Html` (OWASP HTML output), and TypeScript's `html` tagged template automatically escapes every non-`SafeHtml` interpolation.
- **Attribute & URL Guardrails (Java `Markup`):** `Markup.attrs(...)` refuses any attribute starting with `on` (blocking inline event handlers like `onclick`) and passes `href`, `action`, `formaction`, `src`, and `xlink:href` through `Markup.url(...)`, neutralizing `javascript:`, `data:`, and `vbscript:` schemes to `about:invalid#blocked`. Values embedded inside Datastar expressions (`Markup.id`, `Markup.signal`, `Markup.path`, `Markup.localPath`) are validated against strict regexes so user data can never inject expressions.
- **Validated Design Tokens (`ThemeValues`):** Both Java (`dev.tarva.ui.theme.ThemeValues`) and TypeScript (`@tarvajs/ui`'s `ThemeValues`) validate light/dark CSS custom property overrides against `tokens.json`. Java validates every value against a strict CSS grammar per token kind (`COLOR`, `BACKGROUND`, `SHADOW`, `LENGTH`, `NUMBER`, `FONT`), requires mode tokens to specify both light and dark values, and refuses CSS injection characters.
- **Strict Content Security Policy (`ViewCsp`):** `UiViews` (Java) and `Kit.page` (TypeScript) attach a Datastar-safe `Content-Security-Policy` header automatically (`default-src 'self'; script-src 'self' 'unsafe-eval'; ... frame-ancestors 'none'`).

:::tabs
```java Java 27
import dev.tarva.ui.theme.ThemeValues;

ThemeValues brandTheme = new ThemeValues(
    Map.of("--primary", "#2563eb"),
    Map.of("--primary", "#60a5fa"));
// brandTheme.problem() is Optional.empty(); brandTheme.css() emits :root{...}\n.dark{...}
```
```ts TypeScript
import { ClientTheme, Kit, ThemeValues } from "@tarvajs/ui";

const brandTheme = new ThemeValues(
  { "--primary": "#2563eb" },
  { "--primary": "#60a5fa" },
);

const res = Kit.page({
  title: "Branded Portal",
  themeClass: ClientTheme.htmlClass(ClientTheme.resolve(req)),
  themeOverrides: brandTheme,
  body: content,
});
```
:::

## W3C `traceparent` OpenTelemetry Tracing

Both languages include built-in W3C `traceparent` propagation that binds `trace_id` and `span_id` into `Context` (automatically enriching structured logs and outbound `Http` requests) and echoes `traceparent` on HTTP responses.

:::tabs
```java Java 27
import dev.tarva.telemetry.MemorySpanExporter;
import dev.tarva.telemetry.OtlpHttpSpanExporter;
import dev.tarva.telemetry.SpanKind;
import dev.tarva.telemetry.Tracer;
import dev.tarva.telemetry.TracingMiddleware;

// Boot from env (OTEL_SERVICE_NAME, OTEL_EXPORTER_OTLP_ENDPOINT, OTEL_TRACES_EXPORTER=otlp|log|none):
var app = Application.configure(env)
    .withServices(Tracer.KEY, Tracer::boot)
    .withMiddleware(m -> m.append(TracingMiddleware.INSTANCE))
    .build();

// Create custom child spans inside any handler or job:
String result = Tracer.KEY.get().inSpan("billing.charge", SpanKind.CLIENT, () -> chargeStripe());
```
```ts TypeScript
import { Tracer } from "@tarvajs/async";

const tracer = new Tracer();
Application.configure(env).withMiddleware((m) => m.append(tracer.middleware()));
```
:::

Java provides four built-in `SpanExporter` implementations: `OtlpHttpSpanExporter` (POSTs OTLP/HTTP v1 JSON to `<endpoint>/v1/traces` via Tarva's `Http` client), `MemorySpanExporter` (for tests and `TarvaDashboard`), `LogSpanExporter`, and `DiscardSpanExporter`.

## Built-In `TarvaDashboard` Operational UI

Mount `TarvaDashboard` at `/_tarva` (configurable via `prefix`) for a zero-build Horizon/Telescope-style operations UI built on the Tarva UI Kit and Datastar 1.0.5 SSE:

- **Overview (`/_tarva`):** Live heap/RSS memory, compiled route count, failed job count, recorded span count (Java) / runtime PID (TS), and live health probe status (plus `/_tarva/live` SSE refresh in TS).
- **Routes (`/_tarva/routes`):** Every compiled route's HTTP methods, URI pattern, route name, and middleware stack.
- **Failed Jobs (`/_tarva/queues` in Java, `/_tarva/jobs` in TS):** Inspect failed queue jobs with one-click **Retry** and **Flush All** buttons patched live over Datastar SSE.
- **Traces (`/_tarva/traces`):** Recent OpenTelemetry request spans with trace IDs, durations, and status badges.

:::tabs
```java Java 27
import dev.tarva.telemetry.MemorySpanExporter;
import dev.tarva.ui.dashboard.TarvaDashboard;

MemorySpanExporter spanStore = new MemorySpanExporter();

// Default-deny: always supply an explicit authorize predicate!
TarvaDashboard.builder()
    .prefix("/_tarva")
    .authorize(req -> "true".equals(req.header("X-Ops-Authorized")) || Auth.check())
    .probe("database", () -> DB.selectOne(Long.class, "select 1"))
    .traces(spanStore)
    .build()
    .routes(router);
```
```ts TypeScript
import { TarvaDashboard } from "@tarvajs/ui";

const dashboard = new TarvaDashboard({
  prefix: "/_tarva",
  title: "Acme Operations",
  healthProbes: {
    database: async () => { await db.query("SELECT 1"); },
  },
  queue: queueDriver,
  tracer,
});

dashboard.mount(router);
```
:::

:::note Dashboard Security
In Java, `TarvaDashboard` is **default-deny**: requests return `403 Forbidden` until you configure `.authorize(Predicate<Request>)`. In TypeScript, wrap the dashboard routes behind authentication or network-access middleware before exposing `/_tarva` in production.
:::
