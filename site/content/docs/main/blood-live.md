---
title: Tarva Blood: Live Updates and Pages
lead: Send changes to open pages, and build pages with Datastar or Inertia.
---

:::warning Experimental
Tarva Blood is a preview on a pre-alpha language. Do not run it in production. See [Getting Started](../blood/).
:::

## Live Updates

`tarva.broadcast` saves an event in the database, and every server that uses the database sends it to the browsers listening on its channel. Inside `tarva.transaction`, the event goes out only if the transaction commits. No other server is needed.

A stream is an ordinary route, so it checks access like any other:

```blood
fn order_events(order: str) -> http.Response fails { http.Answered } {
    let found = tarva.find_or_fail<Order>(tarva.route_id(order)?)?
    tarva.authorize(owns(tarva.require_user_id()?, found))?
    tarva.event_stream(["orders.${found.id}"])
}

// Elsewhere, such as in a job:
tarva.broadcast<Order>("orders.${order.id}", "OrderShipped", order)?
```

```js
const source = new EventSource("/orders/1/events");
source.addEventListener("OrderShipped", (e) => show(JSON.parse(e.data)));
```

Serve the app with `tarva.serve_live` or `serve_live_worker` instead of `serve` or `serve_worker`, and run `tarva.prune_broadcasts()` on a schedule. A browser that loses its connection catches up on what it missed. These are server-sent events, not the Pusher protocol of the other ports.

## Datastar and Inertia

Both come from packages of their own, [`blood-datastar`](https://github.com/logres-io/blood-datastar) and [`blood-inertia`](https://github.com/logres-io/blood-inertia), which work without Tarva too. Add the one you use to your `package.blood`.

For [Datastar](https://data-star.dev), collect changes to the page and answer with them, or send them to everyone on a channel:

```blood
let patches = datastar.Patches.new()
patches.html(row_of(order), "#orders", .Prepend)
patches.signals<Totals>(totals)
tarva.broadcast_patches("orders", patches)?
patches.respond()
```

For [Inertia](https://inertiajs.com), build a page and render it. List the layers `inertia.VisitState`, your app, `tarva.HandleInertia(config)`, `tarva.VerifyCsrf`, then `tarva.StartSession`:

```blood
fn index() -> http.Response fails { http.Answered } {
    let page = inertia.page("Orders/Index")
    page.prop<Vec<Order>>("orders", recent_orders()?)
    if page.deferred("stats") { page.prop<Stats>("stats", slow_stats()?) }
    tarva.render_page(mut page)
}
```

`deferred` props load after the page shows, `optional` ones only when a partial reload asks, and `merge` adds to a list the browser has. Errors from `input.validate_or_back(path)` arrive as `errors`. `inertia.vite_tags` reads the script and style tags from Vite's manifest.

To render first visits on the server, run the `ssr` script your build makes and list `inertia.HandleSsr(config, ssr)`, then `tarva.KeepFormErrors(config)`, in place of `tarva.HandleInertia`. Provide `http.DnsLookup` and `http.ClientFetch(ssr.client())` before them, with `let ssr = inertia.Ssr {}` for `http://127.0.0.1:13714`. When that server is slow or away, the browser renders the page.
