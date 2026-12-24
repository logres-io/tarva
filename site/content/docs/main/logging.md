---
title: Logging & Tracing
lead: Zero-XML structured key-value logging, ScopedValue/AsyncLocalStorage Context propagation, and built-in OpenTelemetry Tracer with W3C traceparent headers.
---

## Structured Logging

Tarva Java replaces Logback XML with **`tarva-logging`**, a zero-XML SLF4J 2 backend (native-image ready) emitting structured `text` or `json` lines across `stderr`, `stdout`, `file`/`single`, `daily`, `stack`, and `null` channels. Tarva TypeScript ships an identical zero-dependency `Logger` (`@tarvajs/core`) with `FileLogSink`, `DailyFileLogSink`, and `StackLogSink` attached to every `Application` (`Current.app().logger`).

Every log entry automatically includes all **visible** fields from the active `Context` (such as `request_id`, `trace_id`, `span_id`, and `tenant_id`), while **hidden** context keys (`Context.addHidden(...)`) stay out of log output.

:::tabs
```java Java 27
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

private static final Logger log = LoggerFactory.getLogger(BillingHandler.class);

log.atInfo()
    .addKeyValue("invoice_id", invoice.id())
    .addKeyValue("amount_cents", invoice.amountCents())
    .log("invoice charged");

log.atWarn()
    .addKeyValue("gateway", "stripe")
    .setCause(err)
    .log("payment retry scheduled");
```
```ts TypeScript
import { Current } from "@tarvajs/core";

const logger = Current.app().logger;

logger.info("invoice charged", {
  invoice_id: invoice.id,
  amount_cents: invoice.amountCents,
});

logger.warn("payment retry scheduled", {
  gateway: "stripe",
  error: err instanceof Error ? err.message : String(err),
});
```
:::

### Log Levels

Both runtimes support `debug`, `info`, `warn`, `error`, and `off` (plus `trace` in Java). Java's `LogSettings` also accepts Laravel/RFC-5424 level aliases (`notice` -> `info`, `warning` -> `warn`, and `critical`/`alert`/`emergency` -> `error`).

In Java, `io.netty` and `io.vertx` are held at `warn` by default so enabling `LOG_LEVEL=debug` doesn't flood output with framework startup noise. Override per-package thresholds with `LOG_LEVELS` (longest prefix wins):

```bash
LOG_LEVEL=info
LOG_LEVELS=app.jobs=debug,dev.tarva.queue=debug,com.zaxxer=warn
```

## Channels, Formats & Configuration

Configure logging via `LOG_*` environment variables (read automatically when the first logger is requested in Java or by `Logger.fromConfig(config, clock)` in TypeScript):

| Variable | Values | Default | Notes |
| --- | --- | --- | --- |
| `LOG_CHANNEL` | `stderr`, `stdout`, `file` (`single`), `daily`, `stack`, `null` | `stderr` | Supported in both Java and TypeScript (`FileLogSink`, `DailyFileLogSink`, `StackLogSink`) |
| `LOG_FORMAT` | `text`, `json` | `text` | Use `json` in production log collectors |
| `LOG_LEVEL` | `trace`, `debug`, `info`, `warn`, `error`, `off` | `info` | `trace` is Java-only |
| `LOG_LEVELS` | `pkg=level,pkg2=level` | `io.netty=warn,io.vertx=warn` | Java per-prefix overrides |
| `LOG_PATH` | File path | `storage/logs/tarva.log` | `file`/`single`/`daily` log file target |
| `LOG_DAYS` | Positive integer | `14` | `daily` log retention days |
| `LOG_STACK` | Comma-separated channels | `stderr` | `stack` fan-out (e.g. `stderr,daily`) |
| `LOG_REQUESTS` | `true`, `false` | `true` (off in `testing`) | Request access logging toggle |

### Programmatic Configuration & Custom Sinks

:::tabs
```java Java 27
import dev.tarva.logging.LogSettings;
import dev.tarva.logging.Logging;
import org.slf4j.event.Level;

// Reconfigure logging at runtime:
Logging.configure(LogSettings.from(env).withLevel(Level.DEBUG).withJson(true));

// Capture log output into a buffer with a deterministic clock in tests:
ByteArrayOutputStream buffer = new ByteArrayOutputStream();
Logging.configure(LogSettings.defaults().withJson(true), buffer, clock);
```
```ts TypeScript
import { DailyFileLogSink, FileLogSink, Logger, StackLogSink, type LogSink } from "@tarvajs/core";

// Compose file/daily/stack sinks or capture output in tests:
const daily = new DailyFileLogSink({ path: "storage/logs/tarva.log", days: 14 });
const stack = new StackLogSink([new FileLogSink("storage/logs/app.log"), daily]);
const fileLogger = new Logger("info", "json", clock, stack);

const lines: string[] = [];
const memorySink: LogSink = { write: (line) => lines.push(line) };
const logger = new Logger("debug", "json", clock, memorySink);

logger.info("worker started", { queue: "high" });
```
:::

## Contextual Propagation (`Context`)

`Context` stores request-scoped or job-scoped key-value pairs backed by Java's `ScopedValue` (never `ThreadLocal`) and TypeScript's `AsyncLocalStorage`.

- **Visible entries** (`Context.add(...)`, `Context.push(...)`) are automatically emitted on every log line in that scope.
- **Hidden entries** (`Context.addHidden(...)`) stay accessible to application code via `Context.getHidden(...)` without appearing in logs — ideal for internal tokens, actor metadata, or tenant secrets.
- **Automatic queue propagation**: Both visible and hidden `Context` maps are snapshotted when dispatching a queued job and restored inside the worker automatically (see [Queues & Jobs](../queues/)).

:::tabs
```java Java 27
import dev.tarva.context.Context;
import java.util.Map;

// Inside an HTTP request or middleware:
Context.add("tenant_id", tenant.id());
Context.add(Map.of("user_id", user.id(), "plan", tenant.plan()));
Context.addIf("correlation_id", incomingId);     // only set if absent
Context.push("breadcrumbs", "checkout.started"); // appends to a list
Context.addHidden("impersonator_id", adminId);   // excluded from logs

String tenantId = Context.get("tenant_id", String.class);
Object admin = Context.getHidden("impersonator_id");
Context.forget("breadcrumbs");

// Outside an HTTP request (e.g., CLI commands or tests), open an explicit scope:
Context.scope(() -> {
    Context.add("command", "billing:reconcile");
    reconcileAll();
});
```
```ts TypeScript
import { Context } from "@tarvajs/core";

// Inside an HTTP request, middleware, or app.call(...):
Context.add("tenant_id", tenant.id);
Context.add("user_id", user.id);
Context.push("breadcrumbs", "checkout.started");
Context.addHidden("impersonator_id", adminId); // excluded from logs

const tenantId = Context.get<string>("tenant_id");
const admin = Context.getHidden<string>("impersonator_id");
Context.forget("breadcrumbs");
```
:::

## OpenTelemetry Tracing & W3C `traceparent`

Tarva includes a lightweight OpenTelemetry-compatible `Tracer` and `TracingMiddleware` that speak W3C `traceparent` (`00-<traceId>-<spanId>-01`) end-to-end across inbound HTTP requests, outbound `Http` client calls, and queued jobs.

### Mounting `TracingMiddleware`

`TracingMiddleware` parses any incoming `traceparent` header (or generates a new root trace), opens a `SERVER` span, binds `trace_id` and `span_id` into `Context` (automatically correlating every log line with the active trace), and writes `traceparent` onto the HTTP response.

:::tabs
```java Java 27
import dev.tarva.foundation.Application;
import dev.tarva.telemetry.SpanKind;
import dev.tarva.telemetry.Tracer;
import dev.tarva.telemetry.TracingMiddleware;

// Configure via OTEL_SERVICE_NAME (fallback APP_NAME), OTEL_EXPORTER_OTLP_ENDPOINT,
// and OTEL_TRACES_EXPORTER ("otlp", "log", or "none"):
Application app = Application.configure(env)
    .withServices(Tracer.KEY, Tracer::boot)
    .withMiddleware(m -> m.prepend(TracingMiddleware.INSTANCE))
    .build();
```
```ts TypeScript
import { OtlpHttpSpanExporter, Tracer, tracingMiddleware } from "@tarvajs/async";
import { Application, Env } from "@tarvajs/core";

const exporter = new OtlpHttpSpanExporter({
  endpoint: process.env.OTEL_EXPORTER_OTLP_ENDPOINT ?? "http://127.0.0.1:4318/v1/traces",
  serviceName: process.env.OTEL_SERVICE_NAME ?? "tarva-app",
});
const tracer = new Tracer({ exporter });

const app = Application.configure(Env.system())
  .withMiddleware((m) => {
    m.prepend(tracingMiddleware(tracer));
  })
  .withRouting((r) => {
    r.get("/orders", OrderHandlers.index);
  })
  .build();
```
:::

### Creating Child Spans & Outbound Propagation

In Java, wrap internal operations or external calls in `tracer.inSpan(...)` or `try (Span span = tracer.startSpan(...))` — exceptions are recorded onto the span automatically with `SpanStatus.ERROR`. Both Java and TypeScript's [HTTP Client](../http-client/) automatically attach the active `traceparent` header to every outbound request.

```java Java 27
import dev.tarva.telemetry.Span;
import dev.tarva.telemetry.SpanKind;
import dev.tarva.telemetry.SpanStatus;
import dev.tarva.telemetry.Tracer;

Tracer tracer = Tracer.KEY.get();

// Scoped helper (automatically binds Tracer.CURRENT, sets OK, or records exceptions):
ChargeResult charge = tracer.inSpan("billing.charge", SpanKind.CLIENT, () -> {
    return stripeClient.charge(order);
});

// Manual span with custom attributes:
try (Span span = tracer.startSpan("pdf.render", SpanKind.INTERNAL)) {
    span.setAttribute("invoice.id", invoiceId);
    renderPdf(invoiceId);
    span.setStatus(SpanStatus.OK);
}
```

### Testing Traces (`MemorySpanExporter` / `tracer.spans`)

Verify span hierarchy, attributes, error statuses, and `traceparent` propagation in tests without running an OpenTelemetry collector:

:::tabs
```java Java 27
import dev.tarva.telemetry.MemorySpanExporter;
import dev.tarva.telemetry.SpanData;
import dev.tarva.telemetry.Tracer;

MemorySpanExporter exporter = new MemorySpanExporter();
app.run(() -> Tracer.KEY.get().useExporter(exporter));

TestClient.of(app)
    .withHeader("traceparent", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01")
    .get("/api/orders")
    .assertOk()
    .assertHeaderPresent("traceparent");

List<SpanData> spans = exporter.spans();
assertThat(spans).anyMatch(s ->
    s.traceId().equals("4bf92f3577b34da6a3ce929d0e0e4736")
        && "00f067aa0ba902b7".equals(s.parentSpanId())
);
```
```ts TypeScript
import { Tracer } from "@tarvajs/async";
import { TestClient } from "@tarvajs/testing";

const tracer = new Tracer();
// ... mount tracer.middleware() on app ...

const res = await TestClient.of(app)
  .withHeader("traceparent", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01")
  .get("/api/orders");

res.assertOk();
expect(res.header("traceparent")).toMatch(/^00-4bf92f3577b34da6a3ce929d0e0e4736-/);
expect(tracer.spans[0]?.parentSpanId).toBe("00f067aa0ba902b7");
```
:::
