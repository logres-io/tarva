---
title: Post-Quantum & Signed Exports
lead: First-class FIPS 204 ML-DSA, Ed25519+ML-DSA-65 hybrid signatures, FIPS 203 ML-KEM envelopes, and wire-compatible detached signed exports.
---

## Supported Algorithms

Seroni Java uses **JDK 27's native JCA** (`ML-DSA`, `ML-KEM`, `Ed25519`), while Seroni TypeScript uses audited pure-JS **`@noble/post-quantum`** (fully Bun AOT compatible) with **identical wire formats** across both languages:

| Algorithm | Standard | Use Case |
|---|---|---|
| `Ed25519` | RFC 8032 | Classical high-speed signatures |
| `ML-DSA-44` / `65` / `87` | NIST FIPS 204 | Pure post-quantum signatures |
| `Ed25519+ML-DSA-65` | Hybrid | **Default recommendation** — requires *both* classical and PQ signatures to pass |
| `ML-KEM-768` / `1024` | NIST FIPS 203 | Hybrid key encapsulation paired with `AES-256-GCM` (`PqEnvelope`) |

## Detached Signed Exports (`seroni-signed-export/v1`)

Sign CSV, JSON, PDF, or audit-log exports with a detached JSON manifest (`ExportSignatureManifest`) verifiable across both Java and TypeScript services via a rotated `SigningKeyRing`:

:::tabs
```java Java 27
SigningKeyPair kp = SigningKeyPair.generate(SigningAlgorithm.HYBRID_ED25519_ML_DSA_65, "exp-2026");
SigningKeyRing ring = SigningKeyRing.of(kp);

ExportSignatureManifest manifest = ExportSigner.signBytes(
    kp, "ledger.csv", "text/csv", csvBytes, Map.of("tenant", "acme"), clock);

boolean valid = ExportSigner.verifyBytes(ring, csvBytes, manifest);
```
```ts TypeScript
const kp = SigningKeyPair.generate("Ed25519+ML-DSA-65", "exp-2026");
const ring = new SigningKeyRing(kp);

const manifest = ExportSigner.signBytes(
  kp, "ledger.csv", "text/csv", csvBytes, { tenant: "acme" },
);

const valid = ExportSigner.verifyBytes(ring, csvBytes, manifest);
```
:::

## Post-Quantum Envelope Encryption (`PqEnvelope`)

Encrypt payloads to a recipient's `ML-KEM-768` or `ML-KEM-1024` public key (`seroni-pq-envelope/v1`):

```ts
const recipient = PqEnvelope.generateKeyPair("ML-KEM-768");
const sealed = PqEnvelope.seal(recipient, sensitiveBytes);
const plaintext = PqEnvelope.open(recipient, sealed);
```
