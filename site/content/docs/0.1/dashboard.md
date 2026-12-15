---
title: Tracing & Dashboard
lead: Built-in W3C traceparent OpenTelemetry tracing and live Datastar 1.0.5 operational dashboard for health probes, routes, queues, and traces.
---

## W3C `traceparent` Tracing

Attach `TracingMiddleware` (Java) or `tracer.middleware()` (TypeScript) to parse incoming W3C `traceparent` headers, propagate `trace_id` and `span_id` into `Context` and every log line, echo `traceparent` on responses, and record spans (exportable via `OtlpHttpSpanExporter` in Java).

## Built-In `TarvaDashboard`

Mount `TarvaDashboard` at `/_tarva` for an instant zero-Node operational panel built with the Tarva UI Kit + Datastar 1.0.5 live SSE:
- **Overview (`/_tarva`):** Live runtime, RSS/heap memory, route count, failed job count, and health probe status with live SSE refresh (`/_tarva/live`).
- **Routes (`/_tarva/routes`):** Every compiled route, HTTP verb, name, and middleware stack.
- **Failed Jobs (`/_tarva/jobs`):** Live **Retry** and **Flush All** actions patched over Datastar SSE.
- **Traces (`/_tarva/traces`):** Recent OpenTelemetry request spans with duration and status badges.

:::tabs
```java Java 27
TarvaDashboard.builder(views)
    .health(health)
    .queue(queueDriver)
    .tracer(tracer)
    .mount(router);
```
```ts TypeScript
const dashboard = new TarvaDashboard({
  healthProbes: { db: () => DB.query("SELECT 1") },
  queue: queueDriver,
  tracer,
});
dashboard.mount(router);
```
:::
