---
title: Signed Webhooks
lead: Sign and verify outbound and inbound webhooks with replay protection, dual-secret HMAC rotation, and Post-Quantum Ed25519+ML-DSA-65 signatures.
---

## Wire Format (Shared Across Java & TypeScript)

| Header | Example | Purpose |
|---|---|---|
| `X-Tarva-Timestamp` | `1797260400` | Unix epoch seconds (verified against ±5 min tolerance) |
| `X-Tarva-Signature` | hex (HMAC) or base64url (asymmetric) | Signature over `${timestamp}.${rawPayload}` |
| `X-Tarva-Signature-Alg` | `HMAC-SHA256`, `Ed25519`, `Ed25519+ML-DSA-65` | Signature algorithm |
| `X-Tarva-Key-Id` | `wh-pq-1` | Key ID when signing with `SigningKeyPair` |

## Verifying Inbound Webhooks

:::tabs
```java Java 27
// Dual-secret HMAC rotation:
router.post("/webhooks/billing", BillingWebhook::handle)
    .middleware(VerifyWebhookSignature.hmac(currentSecret, previousSecret));

// Or Post-Quantum asymmetric key ring:
router.post("/webhooks/partner", PartnerWebhook::handle)
    .middleware(VerifyWebhookSignature.keyRing(partnerKeys));
```
```ts TypeScript
// Dual-secret HMAC rotation:
router.post("/webhooks/billing", BillingWebhook.handle).middleware(
  verifyWebhookSignature({ mode: "hmac", secret: currentSecret, previousSecret }),
);

// Or Post-Quantum asymmetric key ring:
router.post("/webhooks/partner", PartnerWebhook.handle).middleware(
  verifyWebhookSignature({ mode: "key", keys: partnerKeys }),
);
```
:::
