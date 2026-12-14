---
title: HTTP Client
lead: Expressive outbound HTTP client with HTTP/3 support, automatic W3C traceparent propagation, retries, and zero-network fakes.
---

## Making Requests

Seroni Java wraps JDK 27's virtual-thread-native HTTP/3 `HttpClient` with retries, timeouts, bearer auth, automatic W3C `traceparent` header injection, and `Http.fake(...)` for tests. TypeScript uses the standard Web `fetch` API (native in Node 26 and Bun 1.4).

:::tabs
```java Java 27
HttpResponse res = Http.withToken(apiKey)
    .timeout(Duration.ofSeconds(5))
    .retry(3, Duration.ofMillis(200))
    .post("https://api.stripe.com/v1/charges", payload);

if (res.successful()) {
    Charge charge = res.json(Charge.class);
}
```
```ts TypeScript
const res = await fetch("https://api.stripe.com/v1/charges", {
  method: "POST",
  headers: {
    Authorization: `Bearer ${apiKey}`,
    "Content-Type": "application/json",
    ...(Context.get("trace_id")
      ? { traceparent: `00-${Context.get("trace_id")}-${Context.get("span_id")}-01` }
      : {}),
  },
  body: JSON.stringify(payload),
  signal: AbortSignal.timeout(5000),
});
```
:::
