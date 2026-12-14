---
title: Tracing & Dashboard
lead: Built-in W3C traceparent OpenTelemetry tracing and live Datastar 1.0.5 operational dashboard for health probes, routes, queues, and traces.
---

## W3C `traceparent` Tracing

Attach `TracingMiddleware` (Java) or `tracer.middleware()` (TypeScript) to parse incoming W3C `traceparent` headers, propagate `trace_id` and `span_id` into `Context` and every log line, echo `traceparent` on responses, and record spans (exportable via `OtlpHttpSpanExporter` in Java).

## Built-In `SeroniDashboard`

Mount `SeroniDashboard` at `/_seroni` for an instant zero-Node operational panel built with the Seroni UI Kit + Datastar 1.0.5 live SSE:
- **Overview (`/_seroni`):** Live runtime, RSS/heap memory, route count, failed job count, and health probe status with live SSE refresh (`/_seroni/live`).
- **Routes (`/_seroni/routes`):** Every compiled route, HTTP verb, name, and middleware stack.
- **Failed Jobs (`/_seroni/jobs`):** Live **Retry** and **Flush All** actions patched over Datastar SSE.
- **Traces (`/_seroni/traces`):** Recent OpenTelemetry request spans with duration and status badges.

:::tabs
```java Java 27
SeroniDashboard.builder(views)
    .health(health)
    .queue(queueDriver)
    .tracer(tracer)
    .mount(router);
```
```ts TypeScript
const dashboard = new SeroniDashboard({
  healthProbes: { db: () => DB.query("SELECT 1") },
  queue: queueDriver,
  tracer,
});
dashboard.mount(router);
```
:::
