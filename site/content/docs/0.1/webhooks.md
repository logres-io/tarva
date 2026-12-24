---
title: Signed Webhooks
lead: Sign outbound webhooks and verify inbound webhooks with timestamp replay protection, zero-downtime dual-secret HMAC-SHA256 rotation, and Post-Quantum Ed25519+ML-DSA-65 asymmetric signatures.
---

## Wire Format (Shared Across Java 27 & TypeScript)

Tarva's webhook protocol is **byte-for-byte wire-compatible** between Java 27 (`dev.tarva.webhook`) and TypeScript (`@tarvajs/security`). Every webhook signs `${timestamp}.${rawBodyBytes}` so the timestamp is cryptographically bound to the exact raw payload bytes:

| Header | Constant (Java / TS) | Example | Purpose |
|---|---|---|---|
| `X-Tarva-Timestamp` | `WebhookSignature.TIMESTAMP_HEADER` / `WEBHOOK_HEADERS.timestamp` | `1797260400` | Unix epoch seconds (checked against ±5 min replay window by default) |
| `X-Tarva-Signature` | `WebhookSignature.SIGNATURE_HEADER` / `WEBHOOK_HEADERS.signature` | hex (HMAC) or base64url (asymmetric) | Signature over `${timestamp}.${rawPayload}` |
| `X-Tarva-Signature-Alg` | `WebhookSignature.ALGORITHM_HEADER` / `WEBHOOK_HEADERS.algorithm` | `HMAC-SHA256`, `ML-DSA-65`, `Ed25519+ML-DSA-65` | Algorithm identifier (strictly pinned on verification) |
| `X-Tarva-Key-Id` | `WebhookSignature.KEY_ID_HEADER` / `WEBHOOK_HEADERS.keyId` | `wh-pq-2026` | Signing key ID (present for asymmetric / PQ signatures) |

## Signing Outbound Webhooks

Sign outbound webhook payloads using either a shared secret (`HMAC-SHA256`) or an asymmetric / post-quantum `SigningKeyPair` (`Ed25519`, `ML-DSA-44`/`65`/`87`, or `Ed25519+ML-DSA-65`), then attach the generated headers directly to Tarva's `Http` client:

:::tabs
```java Java 27
import dev.tarva.crypto.pq.SigningKeyPair;
import dev.tarva.httpclient.Http;
import dev.tarva.webhook.WebhookSignature;
import dev.tarva.webhook.WebhookSigner;
import java.nio.charset.StandardCharsets;

byte[] payload = """
    {"event":"invoice.paid","invoice_id":"inv_42"}""".getBytes(StandardCharsets.UTF_8);

// Option A: Shared-secret HMAC-SHA256
WebhookSignature hmacSig = WebhookSigner.signHmac(webhookSecret, payload, clock);

Http.withHeaders(hmacSig.toHeaders())
    .withBody(payload, "application/json")
    .post("https://partner.example.com/webhooks/billing");

// Option B: Post-Quantum Hybrid Ed25519+ML-DSA-65 (partner verifies with your public JWKS)
WebhookSignature pqSig = WebhookSigner.signKey(signingKeyPair, payload, clock);

Http.withHeaders(pqSig.toHeaders())
    .withBody(payload, "application/json")
    .post("https://partner.example.com/webhooks/billing");
```
```ts TypeScript
import { Http } from "@tarvajs/core";
import { WebhookSigner, webhookSignatureToHeaders } from "@tarvajs/security";

const rawJson = JSON.stringify({ event: "invoice.paid", invoice_id: "inv_42" });
const payload = new TextEncoder().encode(rawJson);

// Option A: Shared-secret HMAC-SHA256
const hmacSig = WebhookSigner.signHmac(webhookSecret, payload);

await Http.withHeaders(webhookSignatureToHeaders(hmacSig))
  .withBody(rawJson, "application/json")
  .post("https://partner.example.com/webhooks/billing");

// Option B: Post-Quantum Hybrid Ed25519+ML-DSA-65
const pqSig = WebhookSigner.signKey(signingKeyPair, payload);

await Http.withHeaders(webhookSignatureToHeaders(pqSig))
  .withBody(rawJson, "application/json")
  .post("https://partner.example.com/webhooks/billing");
```
:::

## Verifying Inbound Webhooks (`VerifyWebhookSignature`)

Mount `VerifyWebhookSignature` (Java) or `verifyWebhookSignature(...)` (TypeScript) on inbound webhook routes. The middleware reads the raw request body bytes, validates header presence and timestamp freshness, and verifies the signature in constant time—throwing `401 Unauthorized` on any failure before your handler runs.

### Dual-Secret HMAC Rotation

Pass both `currentSecret` and `previousSecret` during a secret rotation window. Inbound webhooks signed with either secret pass verification seamlessly; once all senders cut over, remove `previousSecret`.

### Post-Quantum & Asymmetric `SigningKeyRing` Verification

For zero-shared-secret integrations, verify inbound webhooks against the sender's `SigningKeyRing` (which can be loaded directly from their JWKS endpoint via `SigningKeyRing.fromJwks(...)` in Java). `VerifyWebhookSignature` pins `X-Tarva-Signature-Alg` to the key's declared algorithm so algorithm-confusion attacks are rejected.

:::tabs
```java Java 27
import dev.tarva.webhook.VerifyWebhookSignature;
import java.time.Duration;

// 1. Single HMAC secret (default ±5 minute tolerance):
router.post("/webhooks/stripe-like", BillingWebhook::handle)
    .middleware(VerifyWebhookSignature.hmac(currentSecret, clock));

// 2. Dual-secret HMAC rotation with explicit tolerance:
router.post("/webhooks/billing", BillingWebhook::handle)
    .middleware(VerifyWebhookSignature.hmac(
        currentSecret,
        previousSecret,
        Duration.ofMinutes(5),
        clock));

// 3. Post-Quantum / Hybrid asymmetric key ring (default ±5 min, or pass custom Duration):
router.post("/webhooks/partner", PartnerWebhook::handle)
    .middleware(VerifyWebhookSignature.keys(partnerKeyRing, Duration.ofMinutes(5), clock));
```
```ts TypeScript
import { verifyWebhookSignature } from "@tarvajs/security";

// 1. Dual-secret HMAC rotation (default toleranceSeconds = 300):
router.post("/webhooks/billing", BillingWebhook.handle).middleware(
  verifyWebhookSignature({
    mode: "hmac",
    secret: currentSecret,
    previousSecret,
    toleranceSeconds: 300,
  }),
);

// 2. Post-Quantum / Hybrid asymmetric key ring:
router.post("/webhooks/partner", PartnerWebhook.handle).middleware(
  verifyWebhookSignature({
    mode: "key",
    keys: partnerKeyRing,
    toleranceSeconds: 300,
  }),
);
```
:::

## Timestamp Tolerance & Replay Protection

Every verification checks `|now - timestamp| <= tolerance` (default **5 minutes / 300 seconds**, matching `WebhookSigner.DEFAULT_TOLERANCE` in Java and `WebhookSigner.DEFAULT_TOLERANCE_SECONDS` in TypeScript). Both past timestamps (replayed requests) and future timestamps beyond the tolerance window are rejected.

:::note Strengthening Replay Protection with Idempotency Keys
Timestamp tolerance bounds the replay window to a few minutes. For financial or state-mutating webhooks (such as `invoice.paid`), combine `VerifyWebhookSignature` with an idempotency check on the event's unique ID (stored in your database or cache with a TTL >= 2 × tolerance) so an identical delivery cannot be processed twice inside the 5-minute window.
:::

## Programmatic Verification (Without Middleware)

When processing webhooks from a queue, multi-tenant lookup (where each tenant has its own secret or key ring), or custom transport, call `WebhookSigner.verifyHmac(...)` or `WebhookSigner.verifyKey(...)` directly:

:::tabs
```java Java 27
import dev.tarva.http.HttpException;
import dev.tarva.http.Request;
import dev.tarva.webhook.WebhookSignature;
import dev.tarva.webhook.WebhookSigner;
import java.time.Duration;

Response handleTenantWebhook(Request req) {
    Tenant tenant = tenants.findOrFail(req.param("tenantId"));
    WebhookSignature sig = new WebhookSignature(
        Long.parseLong(req.header(WebhookSignature.TIMESTAMP_HEADER)),
        req.header(WebhookSignature.ALGORITHM_HEADER),
        req.header(WebhookSignature.KEY_ID_HEADER),
        req.header(WebhookSignature.SIGNATURE_HEADER));

    boolean valid = WebhookSigner.verifyHmac(
        tenant.webhookSecret(),
        tenant.previousWebhookSecret(),
        req.body(),
        sig,
        Duration.ofMinutes(5),
        clock);

    if (!valid) {
        throw HttpException.unauthorized("Invalid tenant webhook signature.");
    }
    return processEvent(tenant, req.body());
}
```
```ts TypeScript
import { HttpException, type TarvaRequest } from "@tarvajs/core";
import { WEBHOOK_HEADERS, WebhookSigner, type WebhookSignature } from "@tarvajs/security";

async function handleTenantWebhook(req: TarvaRequest) {
  const tenant = await tenants.findOrFail(req.param("tenantId"));
  const sig: WebhookSignature = {
    timestamp: Number(req.header(WEBHOOK_HEADERS.timestamp)),
    algorithm: req.header(WEBHOOK_HEADERS.algorithm) ?? "HMAC-SHA256",
    keyId: req.header(WEBHOOK_HEADERS.keyId),
    signature: req.header(WEBHOOK_HEADERS.signature) ?? "",
  };

  const valid = WebhookSigner.verifyHmac(tenant.webhookSecret, req.body, sig, {
    previousSecret: tenant.previousWebhookSecret,
    toleranceSeconds: 300,
  });

  if (!valid) {
    throw HttpException.unauthorized("Invalid tenant webhook signature.");
  }
  return processEvent(tenant, req.body);
}
```
:::

## Testing Webhooks

Test valid signatures, secret rotation, tampered payloads, and expired replays cleanly using `TestClient` and a controllable clock (`MutableClock` in Java, `app.clock` in TypeScript):

:::tabs
```java Java 27
import dev.tarva.testing.MutableClock;
import dev.tarva.testing.TestClient;
import dev.tarva.webhook.WebhookSignature;
import dev.tarva.webhook.WebhookSigner;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;

MutableClock clock = new MutableClock(Instant.parse("2026-06-01T12:00:00Z"));
byte[] body = """
    {"event":"invoice.paid"}""".getBytes(StandardCharsets.UTF_8);

TestClient http = TestClient.of(app);

// 1. Valid signature with current (or previous) secret succeeds:
WebhookSignature sig = WebhookSigner.signHmac(previousSecret, body, clock);
http.withHeaders(sig.toHeaders())
    .withHeader("Content-Type", "application/json")
    .post("/webhooks/billing", new String(body, StandardCharsets.UTF_8))
    .assertOk();

// 2. Tampered body with the same headers is rejected (401):
http.withHeaders(sig.toHeaders())
    .withHeader("Content-Type", "application/json")
    .post("/webhooks/billing", """
        {"event":"invoice.refunded"}""")
    .assertUnauthorized();

// 3. Replaying the original request after 6 minutes fails replay protection (401):
clock.advance(Duration.ofMinutes(6));
http.withHeaders(sig.toHeaders())
    .withHeader("Content-Type", "application/json")
    .post("/webhooks/billing", new String(body, StandardCharsets.UTF_8))
    .assertUnauthorized();
```
```ts TypeScript
import { TestClient } from "@tarvajs/testing";
import { WebhookSigner, webhookSignatureToHeaders } from "@tarvajs/security";

const rawBody = JSON.stringify({ event: "invoice.paid" });
const payload = new TextEncoder().encode(rawBody);
const http = TestClient.of(app);

// 1. Valid signature with previousSecret during rotation succeeds:
const sig = WebhookSigner.signHmac(previousSecret, payload, app.clock.now());
(
  await http
    .withHeaders({ ...webhookSignatureToHeaders(sig), "Content-Type": "application/json" })
    .post("/webhooks/billing", rawBody)
).assertOk();

// 2. Tampered body is rejected with 401:
(
  await http
    .withHeaders({ ...webhookSignatureToHeaders(sig), "Content-Type": "application/json" })
    .post("/webhooks/billing", JSON.stringify({ event: "invoice.refunded" }))
).assertUnauthorized();

// 3. Stale timestamp (> 5 minutes old) is rejected with 401:
const staleDate = new Date(app.clock.now().getTime() - 6 * 60 * 1000);
const staleSig = WebhookSigner.signHmac(currentSecret, payload, staleDate);
(
  await http
    .withHeaders({ ...webhookSignatureToHeaders(staleSig), "Content-Type": "application/json" })
    .post("/webhooks/billing", rawBody)
).assertUnauthorized();
```
:::
