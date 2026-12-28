---
title: Tarva Blood: Running an App
lead: Maintenance mode, metrics, traces, the dashboard and feature flags.
---

:::warning Experimental
Tarva Blood is a preview on a pre-alpha language. Do not run it in production. See [Getting Started](../blood/).
:::

## Maintenance Mode

`down` answers every request with a 503 until `up`, and both work while the database is away. On a server, run them with the built app, in the folder it serves from:

```sh
dist/my-app down --retry=60 --secret=let-me-in-42 --except=/up,/webhooks/*
dist/my-app migrate
dist/my-app up
```

`--retry` sets `Retry-After`, `--except` lists paths that stay open, and opening `/let-me-in-42` lets that browser in for 12 hours. The page is your `ErrorPage`, and files in `public/` are still served. Requests are refused by the running server, so nothing restarts. Queue workers and the schedule keep going: stop them yourself if the migration needs it.

The app is down while the file `storage/framework/down` exists, or the one `MAINTENANCE_FILE` names. Each server has its own, so run `down` on all of them. In a project older than this, add the layer after `tarva.StartSession` and call `tarva.maintenance_command` before `main.blood` opens the database:

```blood
tarva.StartSession(session), tarva.MaintenanceMode(tarva.MaintenanceConfig.from_env()), tarva.JsonErrors,
```

```blood
if tarva.maintenance_command(tarva.command()) catch { e => fail Stopped { reason: e.reason.clone() } } { return }
```

## Metrics

The separate `tarva.metrics` package counts and times requests by route. Make one `Meters` before the workers start, list `tarva.metrics.Measure(meters, token)` last in each worker, and point Prometheus at `GET /metrics` with the token as its bearer token. Without a token, the route does not exist. It also reports how many jobs wait and how many have failed.

## Traces and the Dashboard

Make one `tarva.Traces` before the workers start, and close it after them. In each worker, provide `tarva.Tracer(traces)` before the app, list `tarva.Dashboard(config, traces)` straight after the app, and `tarva.Traced` last. Each request is then recorded by its route, and `tarva.span` measures a step inside it:

```blood
fn pay(order: Order) -> Receipt needs { tarva.Tracing, std.sys.Clock, std.sys.Random } fails { http.Answered } {
    tarva.span<Receipt>("charge the card", || { charge(order)? })?
}
```

A request that arrives with a W3C `traceparent` header continues the caller's trace, and every answer carries the header too. Send `tarva.traceparent()` with your own requests to other services to continue it there.

The dashboard at `/_tarva` shows the jobs that wait, the failed jobs with buttons to retry or delete them, the latest traces and the routes. It is closed to everyone but the users whose ids are in `DASHBOARD_USERS`, separated by commas; `DASHBOARD_PATH` moves it. Each server process keeps its own latest 500 spans in memory, so they are gone after a restart.

To send traces to an OpenTelemetry collector, add the separate `tarva.otel` package. Make the traces with `tarva.Traces.new(tarva.otel.UNSENT_MAX)`, and give this a thread beside the workers:

```blood
let exporter = tarva.otel.Exporter.from_env()? // None unless OTEL_EXPORTER_OTLP_ENDPOINT is set
if exporter is .Some(found) {
    provide { http.DnsLookup, http.ClientFetch(found.client()) } { tarva.otel.export_traces(found, traces, stop) }
}
```

`OTEL_SERVICE_NAME` names the app. Spans are sent once a second and when the app stops. When the collector is away they are logged as dropped, and requests are not held up.

:::note
Blood takes a closure that captures values only in a function, not straight inside a layer's own `fn`. Call `tarva.span`, `tarva.remember` and `tarva.transaction` from a function, as `pay` above does.
:::

## Feature Flags

Write one `Features` layer that decides who gets what:

```blood
layer AppFeatures: tarva.Features {
    fn decide(name: str, scope: str) -> bool fails { http.Answered } {
        match name {
            "new-checkout" => tarva.rollout(name, scope, 20), // 20% of users
            _ => false,
        }
    }
}

if tarva.feature("new-checkout", "user:$id")? { return new_checkout() }
```

The first answer for each scope is kept in the database, so a user does not switch back and forth when the rule changes. `tarva.set_feature(name, scope, on)?` overrides it for one scope, and `tarva.purge_feature(name)?` forgets every answer so that the rule decides again.
