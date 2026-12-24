---
title: CSRF Protection
lead: Protect session-authenticated web routes from cross-site request forgery using Fetch Metadata (Sec-Fetch-Site), constant-time session tokens, XSRF cookies, and automatic Inertia/Datastar integration.
---

## How Tarva CSRF Protection Works

Tarva protects browser-facing web routes against cross-site request forgery using a modern two-layer defense matching Laravel's `PreventRequestForgery` middleware:

1. **Safe Methods Pass Through:** `GET`, `HEAD`, and `OPTIONS` requests never require CSRF validation.
2. **Bearer API Requests (TypeScript):** Requests carrying an `Authorization: Bearer ...` header are automatically exempt in TypeScript's `preventRequestForgery`. (In both runtimes, stateless token APIs normally sit in an `api` middleware group without `StartSession` or CSRF middleware.)
3. **Layer 1 — `Sec-Fetch-Site` Fetch Metadata:** For state-changing methods (`POST`, `PUT`, `PATCH`, `DELETE`), if the browser sends `Sec-Fetch-Site: same-origin` (or `same-site` when `allowSameSite` is enabled for subdomain setups), the request is trusted and passes immediately.
4. **Layer 2 — Constant-Time Session Token Verification:** Otherwise, the request must supply the active session's cryptographic CSRF token via any of:
   - `X-CSRF-TOKEN` request header
   - `X-XSRF-TOKEN` request header (in Java, accepts both the plain token and the `EncryptCookies`-encrypted `XSRF-TOKEN` cookie value echoed by Axios/Inertia)
   - `_token` field in a URL-encoded form or JSON body
   
   Tokens are compared in constant time (`MessageDigest.isEqual` in Java; `crypto.timingSafeEqual` in TypeScript). Every `Session` rotates its CSRF token automatically on `session.regenerate()` and `session.invalidate()`.
5. **Rejection Status & Header:** Failures abort immediately with header `X-CSRF-Error: token-mismatch` — returning HTTP **`403 Forbidden`** in Java (matching Laravel Go/Rust) and HTTP **`419`** (`CSRF token mismatch.`) in TypeScript.
6. **Automatic `XSRF-TOKEN` Cookie:** On every response where a session is active, the middleware attaches an `XSRF-TOKEN` cookie with `HttpOnly=false` and `SameSite=Lax` so JavaScript clients (Inertia, Axios, `fetch`) can read and echo it automatically.

## Enabling CSRF Protection

`PreventRequestForgery` (Java) and `preventRequestForgery` (TypeScript) are included automatically when you register the default `web` middleware group:

:::tabs
```java Java 27
Application app = Application.configure(env)
    .withMiddleware(m -> m
        // Registers encrypt_cookies, start_session, csrf, and group "web":
        .webDefaults()
        // Optional: customize exclusions or subdomain Sec-Fetch-Site support:
        .replace("csrf", PreventRequestForgery.defaults()
            .except("/webhooks/*", "/stripe/*")
            .allowSameSite()))
    .withRouting(Web::routes)
    .build();
```
```ts TypeScript
import { Application } from "@tarvajs/core";
import { preventRequestForgery, registerWebDefaults } from "@tarvajs/security";

const app = Application.configure(env)
  .withMiddleware((m) => {
    registerWebDefaults(m, {
      session: { store: sessionStore },
      csrf: {
        exceptPaths: ["/webhooks/*", "/stripe/*"],
        allowSameSite: false,
      },
    });
  })
  .withRouting(registerWebRoutes)
  .build();
```
:::

## HTML Forms (`_token`)

For traditional HTML forms, include the active session's CSRF token in a hidden `_token` input field:

:::tabs
```java Java 27
// Read the active session token in a handler or view helper:
String token = req.session().token(); // or Current.session().token()

// Render inside your HTML form:
// <form method="POST" action="/posts">
//   <input type="hidden" name="_token" value="${token}">
//   ...
// </form>
```
```ts TypeScript
import { Session } from "@tarvajs/security";
import { html } from "@tarvajs/ui";

const token = Session.current().csrfToken;

const form = html`
  <form method="POST" action="/posts">
    <input type="hidden" name="_token" value="${token}" />
    <button type="submit">Save</button>
  </form>
`;
```
:::

## Excluding URIs & Routes

There are two ways to opt specific endpoints (such as inbound payment webhooks) out of CSRF verification:

### 1. Path Patterns on the Middleware (`except` / `exceptPaths`)

Both runtimes support glob wildcards (`*`). In TypeScript, non-glob paths like `"/webhooks"` match at segment boundaries (`/webhooks` and `/webhooks/...`, never `/webhooks-evil`).

:::tabs
```java Java 27
.replace("csrf", PreventRequestForgery.defaults().except("/webhooks/*", "/callbacks/*"))
```
```ts TypeScript
preventRequestForgery({ exceptPaths: ["/webhooks", "/callbacks/*"] })
```
:::

### 2. Per-Route `.withoutMiddleware(...)`

Exclude CSRF directly on an individual route declared inside a `web` group:

:::tabs
```java Java 27
router.middleware("web").group(web -> {
    web.post("/webhooks/stripe", StripeWebhook::handle)
        .withoutMiddleware("csrf"); // or .withoutMiddleware(PreventRequestForgery.class)
});
```
```ts TypeScript
router.middleware("web").group((web) => {
  web.post("/webhooks/stripe", handleStripeWebhook).withoutMiddleware("csrf");
});
```
:::

:::warning Always Authenticate Excluded Webhook Endpoints
Never exclude an endpoint from CSRF without replacing it with another authenticity check. For third-party webhooks, attach `VerifyWebhookSignature` / `verifyWebhookSignature` — see [Signed Webhooks](../webhooks/).
:::

## Inertia.js, Datastar & SPA Requests

- **Inertia.js & Axios:** Both Java and TypeScript automatically set the readable `XSRF-TOKEN` cookie (`HttpOnly=false`) on every `web` response. Axios and Inertia's client router read `XSRF-TOKEN` and send it back in the `X-XSRF-TOKEN` header automatically on every non-GET visit. In Java, even when `EncryptCookies` encrypts `XSRF-TOKEN` on the wire, `PreventRequestForgery` decrypts the `X-XSRF-TOKEN` header automatically before verifying it against `session.token()`.
- **Datastar:** Same-origin browser requests issued by Datastar (`@post`, `@put`, `@patch`, `@delete`) automatically carry `Sec-Fetch-Site: same-origin` in all modern browsers and pass Layer 1 verification with zero boilerplate. You can also pass `X-CSRF-TOKEN` in custom headers if supporting non-browser or cross-subdomain clients.
- **Cross-Subdomain SPAs:** When your SPA runs on `app.example.com` and sends cookie-authenticated requests to `api.example.com`:
  1. Configure `HandleCors` / `handleCors` with `supportsCredentials: true` and your exact origin (`https://app.example.com`), allowing `X-CSRF-TOKEN` and `X-XSRF-TOKEN` headers (included by default in `CorsConfig.forOrigins(...)` / `corsForOrigins(...)`).
  2. Configure the session cookie domain (`.example.com`) and `SameSite=Lax` (or `None` + `Secure` for cross-site).
  3. Enable `.allowSameSite()` (Java) or `allowSameSite: true` (TypeScript) if you want same-site subdomain requests to pass via Fetch Metadata, or have the SPA hit a `GET` endpoint first to receive the `XSRF-TOKEN` cookie and send it in `X-XSRF-TOKEN`.

## Testing CSRF Protection

Understanding how `TestClient` interacts with `Sec-Fetch-Site` makes writing both happy-path form tests and explicit CSRF-rejection tests straightforward:

- **Java `TestClient`:** Sends `Sec-Fetch-Site: same-origin` by default so normal `postForm(...)` feature tests do not need to scrape tokens manually. To test CSRF rejection or explicit `_token` / `X-CSRF-TOKEN` behavior, call `.withoutHeader("Sec-Fetch-Site")` (or `.withHeader("Sec-Fetch-Site", "cross-site")`).
- **TypeScript `TestClient`:** Does not inject `Sec-Fetch-Site` automatically; pass `Sec-Fetch-Site: same-origin`, `X-CSRF-TOKEN`, `X-XSRF-TOKEN`, or `_token` explicitly when posting to CSRF-protected routes.

:::tabs
```java Java 27
TestClient browser = TestClient.of(app);

// 1. Prime session & verify XSRF-TOKEN cookie is emitted:
TestResponse page = browser.get("/posts/create")
    .assertOk()
    .assertCookiePresent("XSRF-TOKEN");

// 2. Normal test form post passes via default Sec-Fetch-Site: same-origin:
browser.postForm("/posts", Map.of("title", "Hello")).assertRedirect();

// 3. Verify CSRF blocks cross-site / tokenless requests (403 + X-CSRF-Error):
browser.withoutHeader("Sec-Fetch-Site")
    .postForm("/posts", Map.of("title", "Forged"))
    .assertForbidden()
    .assertHeader("X-CSRF-Error", "token-mismatch");

// 4. Verify explicit X-XSRF-TOKEN header passes without Sec-Fetch-Site:
String xsrf = page.response().cookies().stream()
    .filter(c -> c.name().equals("XSRF-TOKEN"))
    .findFirst().orElseThrow().value();
browser.withoutHeader("Sec-Fetch-Site")
    .withHeader("X-XSRF-TOKEN", xsrf)
    .postForm("/posts", Map.of("title", "Verified"))
    .assertRedirect();
```
```ts TypeScript
import { TestClient } from "@tarvajs/testing";

const client = TestClient.of(app);

// 1. Prime session & read XSRF-TOKEN cookie:
const page = (await client.get("/posts/create")).assertOk();
const xsrfCookie = page.header("set-cookie")?.match(/XSRF-TOKEN=([^;]+)/)?.[1] ?? "";

// 2. Missing token & missing Sec-Fetch-Site fails with 419:
(await client.postForm("/posts", { title: "Forged" }))
  .assertStatus(419)
  .assertHeader("x-csrf-error", "token-mismatch");

// 3. Sending matching X-CSRF-TOKEN (or Sec-Fetch-Site: same-origin) succeeds:
(await client.withHeader("X-CSRF-TOKEN", xsrfCookie).postForm("/posts", { title: "Verified" }))
  .assertRedirect();
```
:::
