---
title: Encryption & Hashing
lead: Authenticated AES-256-GCM encryption with APP_KEY rotation, redacted Encrypted<T> wrappers, and Argon2id / scrypt password hashing.
---

## Symmetric Encryption & Key Rotation

`Encrypter` uses authenticated `AES-256-GCM` with `APP_KEY` and transparently decrypts legacy ciphertexts using `APP_PREVIOUS_KEYS`. Wrap sensitive decrypted values in `Encrypted<T>` so `toString()` and JSON serialization always emit `[REDACTED]`.

:::tabs
```java Java 27
Encrypter enc = new Encrypter(primaryKey, previousKeys);
String token = enc.encrypt("payroll-secret");
Encrypted<String> secret = enc.decryptSecret(token);
// secret.toString() -> "[REDACTED]"; secret.reveal() -> "payroll-secret"
```
```ts TypeScript
const enc = new Encrypter(primaryKey, previousKeys);
const token = enc.encrypt("payroll-secret");
const secret = enc.decryptSecret(token);
// String(secret) === "[REDACTED]"; secret.reveal() === "payroll-secret"
```
:::

## Password Hashing

- **Java 27:** Pure-Java RFC 9106 **Argon2id** (and BCrypt) with zero native JNI dependencies.
- **TypeScript:** Native Zig `Bun.password` (`argon2id`) on Bun, built-in `node:crypto.scrypt` on Node — both verifying cross-runtime hashes cleanly.

## Signed URLs

Generate tamper-proof expiring download or verification links with `SignedUrl.sign(url, secret, expiresAt)` and validate with `SignedUrl.assertValid(...)`.
