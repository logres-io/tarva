---
title: Post-Quantum & Signed Exports
lead: First-class NIST FIPS 204 ML-DSA, Ed25519+ML-DSA-65 hybrid signatures, NIST FIPS 203 ML-KEM envelopes, SigningKeyRing rotation, and detached signed exports across Java 27 and TypeScript.
---

## Supported Algorithms & Runtime Primitives

Tarva ships post-quantum cryptography out of the box with zero native C/JNI build steps:

- **Java 27 (`dev.tarva.crypto.pq`):** Uses **JDK 27's built-in JCA providers** (JEP 496 `ML-KEM`, JEP 497 `ML-DSA`, and `Ed25519`)—zero external crypto dependencies.
- **TypeScript (`@tarvajs/security`):** Uses audited pure-TypeScript **`@noble/post-quantum`** (`ml_dsa44`/`65`/`87`, `ml_kem768`/`1024`) paired with Node/Bun `node:crypto` (`Ed25519` & `AES-256-GCM`), fully compatible with Bun AOT single-file compilation.

| Algorithm | Standard | Security Level | Java Enum (`SigningAlgorithm` / `KemAlgorithm`) | TypeScript Literal | Use Case |
|---|---|---|---|---|---|
| `Ed25519` | RFC 8032 | Classical 128-bit | `SigningAlgorithm.ED25519` (`id() = "EdDSA"`) | `"Ed25519"` | High-speed classical signatures |
| `ML-DSA-44` | NIST FIPS 204 | Category 2 | `SigningAlgorithm.ML_DSA_44` | `"ML-DSA-44"` | Compact pure PQ signatures |
| `ML-DSA-65` | NIST FIPS 204 | Category 3 | `SigningAlgorithm.ML_DSA_65` | `"ML-DSA-65"` | Recommended pure PQ signatures |
| `ML-DSA-87` | NIST FIPS 204 | Category 5 | `SigningAlgorithm.ML_DSA_87` | `"ML-DSA-87"` | Maximum-security pure PQ signatures |
| `Ed25519+ML-DSA-65` | Hybrid | Classical + Cat. 3 | `SigningAlgorithm.HYBRID_ED25519_ML_DSA_65` | `"Ed25519+ML-DSA-65"` | **Default recommendation** — requires *both* signatures to pass |
| `ML-KEM-768` | NIST FIPS 203 | Category 3 | `KemAlgorithm.ML_KEM_768` | `"ML-KEM-768"` | Default PQ key encapsulation (`PqEnvelope`) |
| `ML-KEM-1024` | NIST FIPS 203 | Category 5 | `KemAlgorithm.ML_KEM_1024` | `"ML-KEM-1024"` | Maximum-security PQ key encapsulation |

### Hybrid Signature Wire Format

Both Java 27 and TypeScript pack `Ed25519+ML-DSA-65` hybrid signatures using the exact same binary wire layout:

```text
[ 4-byte big-endian uint32: ed25519SigLen ][ ed25519Sig ][ mlDsa65Sig ]
```

During verification, **both** the classical Ed25519 signature and the post-quantum ML-DSA-65 signature must pass. If either fails, verification returns `false`—giving you defense-in-depth during the post-quantum transition.

## Digital Signatures (`SigningKeyPair`)

Generate keypairs, sign arbitrary byte payloads, strip private keys before distribution (`publicOnly()` in Java), and export public JWKs.

:::tabs
```java Java 27
import dev.tarva.crypto.pq.SigningAlgorithm;
import dev.tarva.crypto.pq.SigningKeyPair;
import java.nio.charset.StandardCharsets;
import java.util.Map;

// Note argument order in Java: (kid, algorithm, clock)
SigningKeyPair kp = SigningKeyPair.generate(
    "sig-2026-01",
    SigningAlgorithm.HYBRID_ED25519_ML_DSA_65,
    clock);

byte[] message   = "settlement-batch-2026-06".getBytes(StandardCharsets.UTF_8);
byte[] signature = kp.sign(message);

// Distribute only the public verification key to downstream services:
SigningKeyPair verifier = kp.publicOnly();
assertFalse(verifier.canSign());
assertTrue(verifier.verify(message, signature));

// Export / import verify-only public JWK:
Map<String, Object> jwk = verifier.toJwk();
SigningKeyPair imported = SigningKeyPair.fromJwk(jwk);
assertTrue(imported.verify(message, signature));
```
```ts TypeScript
import { SigningKeyPair } from "@tarvajs/security";

// Default algorithm is "Ed25519+ML-DSA-65"; kid is optional:
const kp = SigningKeyPair.generate("Ed25519+ML-DSA-65", "sig-2026-01");

const message   = new TextEncoder().encode("settlement-batch-2026-06");
const signature = kp.sign(message);

const valid = kp.verify(message, signature); // true

// Export public JWK (kty: "OKP" for Ed25519, "AKP" for ML-DSA-*, "HYBRID" for hybrid):
const jwk = kp.toPublicJwk();
```
:::

## Zero-Downtime Key Rotation (`SigningKeyRing`)

`SigningKeyRing` is an **immutable** key ring holding one active signing key plus any previous/grace-period verification keys. Calling `rotate(next)` returns a new `SigningKeyRing` with `next` as the active signer while preserving all existing keys for verifying previously signed JWTs, exports, and webhooks.

In Java 27, `rotate(next)` also automatically strips private keys (`publicOnly()`) from retired keys, `revoke(kid)` removes a retired key once its grace window ends (refusing to revoke the active key), and `SigningKeyRing.fromJwks(map)` reconstructs a verify-only ring from a remote JWKS document.

:::tabs
```java Java 27
import dev.tarva.crypto.pq.SigningAlgorithm;
import dev.tarva.crypto.pq.SigningKeyPair;
import dev.tarva.crypto.pq.SigningKeyRing;
import java.util.Map;

SigningKeyPair k1 = SigningKeyPair.generate("key-2026-01", SigningAlgorithm.HYBRID_ED25519_ML_DSA_65, clock);
SigningKeyPair k2 = SigningKeyPair.generate("key-2026-07", SigningAlgorithm.HYBRID_ED25519_ML_DSA_65, clock);

SigningKeyRing ring = SigningKeyRing.of(k1);

// Rotate to k2 (immutable: assigns new ring; k1 stays as publicOnly() for verification):
ring = ring.rotate(k2);
assertEquals("key-2026-07", ring.active().kid());
assertNotNull(ring.find("key-2026-01"));

// Publish JWKS ({"keys": [...]}) and import on a verifying service:
Map<String, Object> jwks = ring.toJwks();
SigningKeyRing remoteVerifier = SigningKeyRing.fromJwks(jwks);

// Retire k1 permanently after the grace period expires:
ring = ring.revoke("key-2026-01");
```
```ts TypeScript
import { SigningKeyPair, SigningKeyRing } from "@tarvajs/security";

const k1 = SigningKeyPair.generate("Ed25519+ML-DSA-65", "key-2026-01");
const k2 = SigningKeyPair.generate("Ed25519+ML-DSA-65", "key-2026-07");

let ring = new SigningKeyRing(k1);

// rotate() is immutable and returns a new SigningKeyRing keeping k1 for verification:
ring = ring.rotate(k2);
ring.active.kid;        // "key-2026-07"
ring.find("key-2026-01"); // still present for verifying older signatures

// Export {"keys": [...]} for /.well-known/jwks.json:
const jwks = ring.toJwks();
```
:::

## Detached Signed Exports (`tarva-signed-export/v1`)

Sign regulatory exports, CSV ledgers, PDF reports, or audit archives with a detached JSON manifest (`ExportSignatureManifest`). The manifest binds the file's `contentName`, `contentType`, `contentLength`, `sha256` digest, `signedAt` timestamp, and sorted `metadata` entries into a deterministic canonical signing input (`tarva-signed-export/v1`) identical across Java 27 and TypeScript.

In Java 27, `ExportSigner.signFile(...)`, `signStream(...)`, `verifyFile(...)`, and `verifyStream(...)` compute the SHA-256 digest incrementally in 8 KiB chunks so multi-gigabyte exports never buffer into memory.

:::tabs
```java Java 27
import dev.tarva.crypto.pq.ExportSignatureManifest;
import dev.tarva.crypto.pq.ExportSigner;
import dev.tarva.crypto.pq.SigningAlgorithm;
import dev.tarva.crypto.pq.SigningKeyPair;
import dev.tarva.crypto.pq.SigningKeyRing;
import java.nio.file.Path;
import java.util.Map;

SigningKeyPair kp = SigningKeyPair.generate(
    "exp-2026", SigningAlgorithm.HYBRID_ED25519_ML_DSA_65, clock);
SigningKeyRing ring = SigningKeyRing.of(kp);

// Sign in-memory bytes:
ExportSignatureManifest manifest = ExportSigner.signBytes(
    kp, "ledger.csv", "text/csv", csvBytes, Map.of("tenant", "acme"), clock);

// Or stream directly from disk without buffering into RAM:
ExportSignatureManifest fileManifest = ExportSigner.signFile(
    kp, Path.of("/var/exports/audit-2026.tar.gz"), "application/gzip",
    Map.of("tenant", "acme", "period", "2026-Q2"), clock);

// Serialize the detached manifest as JSON (e.g. ledger.csv.sig.json):
byte[] manifestJson = manifest.toJsonBytes();
ExportSignatureManifest parsed = ExportSignatureManifest.fromJson(manifestJson);

// Verify bytes, files, or streams against a rotated SigningKeyRing:
boolean bytesOk = ExportSigner.verifyBytes(ring, csvBytes, parsed);
boolean fileOk  = ExportSigner.verifyFile(ring, Path.of("/var/exports/audit-2026.tar.gz"), fileManifest);
```
```ts TypeScript
import { ExportSigner, SigningKeyPair, SigningKeyRing } from "@tarvajs/security";

const kp   = SigningKeyPair.generate("Ed25519+ML-DSA-65", "exp-2026");
const ring = new SigningKeyRing(kp);

// Sign exported bytes with detached tarva-signed-export/v1 manifest:
const manifest = ExportSigner.signBytes(
  kp,
  "ledger.csv",
  "text/csv",
  csvBytes,
  { tenant: "acme" },
);

// Persist `JSON.stringify(manifest)` alongside the exported file.
// Later verify integrity, algorithm pinning, metadata, and signature:
const valid = ExportSigner.verifyBytes(ring, csvBytes, manifest);
```
:::

### Verification Guarantees

`ExportSigner.verify*` rejects the export (`false`) if *any* of the following fail:

- `manifest.format` is not `"tarva-signed-export/v1"`
- `manifest.kid` is missing from the `SigningKeyRing`, or its algorithm does not match `manifest.algorithm` (strict algorithm pinning)
- The file byte length or SHA-256 digest differs by even a single bit
- Any metadata key/value, `contentName`, `contentType`, or `signedAt` timestamp was altered
- The classical, post-quantum, or hybrid signature fails verification

## Post-Quantum Envelope Encryption (`PqEnvelope`)

Protect sensitive data at rest or in transit against "harvest now, decrypt later" adversaries using **NIST FIPS 203 ML-KEM** (`ML-KEM-768` or `ML-KEM-1024`) paired with authenticated **`AES-256-GCM`**:

1. The sender encapsulates a fresh 256-bit symmetric data-encryption key (DEK) to the recipient's ML-KEM public key.
2. The payload is encrypted under that DEK with a random 96-bit IV and `AES-256-GCM`.
3. Only the holder of the matching ML-KEM private key can decapsulate the DEK and open the envelope.

:::tabs
```java Java 27
import dev.tarva.crypto.pq.KemAlgorithm;
import dev.tarva.crypto.pq.PqEnvelope;
import dev.tarva.crypto.pq.PqKeyPair;
import java.util.Map;

PqKeyPair recipient = PqKeyPair.generate("kem-2026", KemAlgorithm.ML_KEM_768);

// Sender only needs recipient.publicOnly(); metadata is authenticated via GCM AAD:
PqEnvelope sealed = PqEnvelope.seal(
    recipient.publicOnly(),
    sensitiveBytes,
    Map.of("tenant", "acme", "classification", "restricted"));

// Serialize to/from JSON for storage or transport:
byte[] json = sealed.toJsonBytes();
PqEnvelope restored = PqEnvelope.fromJson(json);

// Recipient opens with the full keypair (private key required; kid is checked):
byte[] plaintext = restored.open(recipient);
```
```ts TypeScript
import { PqEnvelope } from "@tarvajs/security";

const recipient = PqEnvelope.generateKeyPair("ML-KEM-768", "kem-2026");

// Sender only needs { kid, algorithm, publicKey }:
const sealed = PqEnvelope.seal(
  { kid: recipient.kid, algorithm: recipient.algorithm, publicKey: recipient.publicKey },
  sensitiveBytes,
);

// Recipient decapsulates and decrypts:
const plaintext = PqEnvelope.open(recipient, sealed);
```
:::

:::note Java & TypeScript `PqEnvelope` Format Differences
Both runtimes implement FIPS 203 `ML-KEM-768`/`1024` + `AES-256-GCM` envelopes tagged `"tarva-pq-envelope/v1"`, with two API-level differences to keep in mind:
- **Java 27** accepts a `Map<String, String> metadata` parameter that is authenticated via AES-GCM AAD (`format`, `kid`, `kemAlgorithm`, sorted `metadata`), derives the 32-byte AES key directly via JDK 27's `KEM.Encapsulator.encapsulate(0, 32, "AES")`, and stores the GCM tag appended to `ciphertext`.
- **TypeScript** derives the 32-byte AES key via `SHA-256(sharedSecret)` and stores `tag` as a separate base64url JSON field without AAD metadata.

For cross-language interoperability between Java and TypeScript services, use `ExportSigner` (`tarva-signed-export/v1`), `SigningKeyPair` (`Ed25519+ML-DSA-65` / `ML-DSA-*`), `WebhookSigner`, and Tarva Passport tokens.
:::
