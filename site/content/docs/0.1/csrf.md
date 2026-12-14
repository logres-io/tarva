---
title: CSRF Protection
lead: Protect session-authenticated web routes against cross-site request forgery automatically.
---

## How It Works

Every active `Session` holds a cryptographically random `csrfToken` rotated automatically on `session.regenerate()` and `session.invalidate()`. When `PreventRequestForgery` / `preventRequestForgery` is attached to your `web` group:

1. Safe methods (`GET`, `HEAD`, `OPTIONS`) pass through untouched.
2. Stateless `Authorization: Bearer ...` API requests are automatically exempt.
3. State-changing session requests (`POST`, `PUT`, `PATCH`, `DELETE`) must supply the matching token via `X-CSRF-Token`, `X-XSRF-Token`, or the `_token` form field — compared in constant time (`timingSafeEqual` / `MessageDigest.isEqual`).
4. Mismatches return HTTP **`419`** (`CSRF token mismatch`).

:::tabs
```java Java 27
m.group("web",
    StartSession.of(sessionStore),
    PreventRequestForgery.except("/webhooks/stripe"));
```
```ts TypeScript
m.group("web",
  startSession({ store: sessionStore }),
  preventRequestForgery({ exceptPaths: ["/webhooks/"] }),
);
```
:::

:::warning Webhook Endpoints
Always exclude inbound webhook paths from CSRF and protect them with [Signed Webhooks](../webhooks/) (`verifyWebhookSignature`) instead.
:::
