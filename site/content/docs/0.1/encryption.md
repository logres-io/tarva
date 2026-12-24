---
title: Encryption & Hashing
lead: Authenticated AES encryption with APP_KEY rotation, redacted Encrypted<T> wrappers, cookie encryption, Argon2id / bcrypt / scrypt password hashing, and signed URLs.
---

## Symmetric Encryption (`Encrypter` & `Crypt`)

Tarva provides authenticated symmetric encryption backed by `APP_KEY` and zero-downtime key rotation via `APP_PREVIOUS_KEYS`:

- **Java 27 (`dev.tarva.crypt.Encrypter` & `Crypt`):** Laravel-compatible authenticated encryption supporting four `APP_CIPHER` modes: `AES-256-CBC` (default, paired with constant-time HMAC-SHA256), `AES-128-CBC`, `AES-256-GCM`, and `AES-128-GCM`. Register `Encrypter.KEY` via `Encrypter::boot` and call the static `Crypt` facade anywhere in your app.
- **TypeScript (`Encrypter` in `@tarvajs/security`):** Uses authenticated `AES-256-GCM` (12-byte random IV, 128-bit GCM auth tag) with 32-byte `base64:...` keys and seamless fallback through `previousKeys`.

:::tabs
```java Java 27
import dev.tarva.crypt.Cipher;
import dev.tarva.crypt.Crypt;
import dev.tarva.crypt.Encrypter;
import dev.tarva.crypt.EncryptionConfig;

// Using the static Crypt facade (reads APP_KEY / APP_PREVIOUS_KEYS / APP_CIPHER):
String token = Crypt.encryptString("payroll-secret");
String plain = Crypt.decryptString(token);

// Encrypt & decrypt typed JSON objects (records, maps, lists):
String payload = Crypt.encrypt(new BankDetails("12345678", "021000021"));
BankDetails details = Crypt.decrypt(payload, BankDetails.class);

// Or instantiate Encrypter directly with AES-256-GCM:
Encrypter gcm = Encrypter.of(EncryptionConfig.of(appKey, Cipher.AES_256_GCM));
String sealed = gcm.encryptString("payroll-secret");
```
```ts TypeScript
import { Encrypter } from "@tarvajs/security";

const encrypter = new Encrypter(process.env.APP_KEY!);

const token = encrypter.encrypt("payroll-secret");
const plain = encrypter.decrypt(token);
```
:::

## Generating Keys (`key:generate`)

Both Java (`tarva-console`) and TypeScript (`@tarvajs/console`) include `key:generate` to write `APP_KEY` directly into `.env` (refusing to overwrite an existing key unless `--force` is passed):

```bash
tarva key:generate          # writes APP_KEY=base64:... into .env
tarva key:generate --show   # prints a key to stdout without modifying .env
tarva key:generate --force  # replaces an existing APP_KEY in .env
```

You can also generate keys programmatically in either language:

:::tabs
```java Java 27
String defaultKey = Crypt.generateKey();                    // 32-byte key (AES-256)
String gcmKey     = Crypt.generateKey(Cipher.AES_256_GCM);  // base64:...
```
```ts TypeScript
import { Encrypter } from "@tarvajs/security";

const key = Encrypter.generateKey(); // "base64:<32 random bytes>"
```
:::

## Zero-Downtime Key Rotation (`APP_PREVIOUS_KEYS`)

When rotating `APP_KEY`, move the retiring key(s) into `APP_PREVIOUS_KEYS` (comma-separated in `.env`). New ciphertexts are always encrypted with `APP_KEY`, while decryption tries `APP_KEY` first and then walks `APP_PREVIOUS_KEYS` in order.

In Java 27, `Crypt.decryptStringResult(payload)` returns a `Decrypted(String value, boolean usesPreviousKey)` record so background jobs or read paths can detect legacy ciphertexts and re-encrypt them lazily under the active key:

:::tabs
```java Java 27
import dev.tarva.crypt.Crypt;
import dev.tarva.crypt.Decrypted;

// .env:
// APP_KEY=base64:<new-32-byte-key>
// APP_PREVIOUS_KEYS=base64:<old-key-1>,base64:<old-key-2>
// APP_CIPHER=AES-256-GCM

Decrypted result = Crypt.decryptStringResult(storedCiphertext);
String secret = result.value();

if (result.usesPreviousKey()) {
    // Lazily re-encrypt under the current APP_KEY:
    repo.updateEncryptedSecret(recordId, Crypt.encryptString(secret));
}
```
```ts TypeScript
import { Encrypter } from "@tarvajs/security";

const encrypter = new Encrypter(
  process.env.APP_KEY!,
  (process.env.APP_PREVIOUS_KEYS ?? "").split(",").filter(Boolean),
);

// Transparently decrypts ciphertexts encrypted with APP_KEY or any previous key:
const secret = encrypter.decrypt(storedCiphertext);
// Re-encrypting always uses the primary APP_KEY:
const reencrypted = encrypter.encrypt(secret);
```
:::

## Redacted Secret Wrappers (`Encrypted<T>`)

Wrap sensitive decrypted values in `Encrypted<T>` so secrets cannot accidentally leak into application logs, exception traces, or JSON API responses:

- **Java 27 (`dev.tarva.crypt.Encrypted<T>`):** `toString()` always returns `"Encrypted([redacted])"`, and Tarva's Jackson `EncryptedSerializer` **throws `IllegalStateException` if an `Encrypted<T>` field is ever serialized to JSON**—catching accidental secret leaks during development and tests.
- **TypeScript (`Encrypted<T>` in `@tarvajs/security`):** Both `toString()` and `toJSON()` always emit `"[REDACTED]"`; callers must explicitly call `.reveal()` to access the underlying plaintext.

:::tabs
```java Java 27
import dev.tarva.crypt.Crypt;
import dev.tarva.crypt.Decrypted;
import dev.tarva.crypt.Encrypted;

Decrypted dec = Crypt.decryptStringResult(ciphertext);
Encrypted<String> apiSecret = new Encrypted<>(dec.value(), dec.usesPreviousKey());

apiSecret.toString();       // "Encrypted([redacted])"
apiSecret.value();          // actual plaintext (explicit access)
apiSecret.usesPreviousKey();// true if decrypted via APP_PREVIOUS_KEYS
// Json.string(apiSecret)   -> throws IllegalStateException (refuses JSON serialization)
```
```ts TypeScript
import { Encrypted, Encrypter } from "@tarvajs/security";

const secret: Encrypted<string> = encrypter.decryptSecret(ciphertext);

String(secret);        // "[REDACTED]"
JSON.stringify(secret); // "\"[REDACTED]\""
secret.reveal();       // actual plaintext (explicit access)
```
:::

## Cookie Encryption (`EncryptCookies` / `encryptCookies`)

Mount `dev.tarva.cookie.EncryptCookies` (Java 27) or `encryptCookies(encrypter, options)` (TypeScript `@tarvajs/security`) in your `web` middleware group (typically *before* `StartSession` / `startSession`) to transparently encrypt every outgoing cookie and decrypt every incoming cookie:

- Each cookie's ciphertext is **cryptographically bound to its cookie name** via HMAC (`CookieCipher`), so copying the encrypted value of one cookie into another fails decryption.
- Tampered, corrupted, or foreign incoming cookies are silently discarded (`request.cookie(name)` returns `null` / `undefined`).
- Exclude specific client-readable cookies (such as UI theme or locale preferences) with `EncryptCookies.except(...)` / `{ except: [...] }`.

:::tabs
```java Java 27
import dev.tarva.cookie.EncryptCookies;
import dev.tarva.session.StartSession;

router.group(web -> {
    web.middleware(
        EncryptCookies.except("theme", "locale"),
        StartSession.INSTANCE);
    // All other cookies (including session and remember_web) are encrypted automatically.
});
```
```ts TypeScript
import { Encrypter, encryptCookies, startSession } from "@tarvajs/security";

const encrypter = new Encrypter(process.env.APP_KEY!);

router.group((web) => {
  web.middleware(
    encryptCookies(encrypter, { except: ["theme", "locale"] }),
    startSession({ store: sessionStore }),
  );
  // All other cookies are encrypted with name-bound CookieCipher HMAC automatically.
});
```
:::

## Password Hashing

### Java 27 (`dev.tarva.hash.Hash` & `Hasher`)

Java 27's `Hasher` supports both **bcrypt** (`$2b$`/`$2a$`/`$2y$`, default) and **pure-Java RFC 9106 Argon2id** (`$argon2id$v=19$...`, zero native JNI dependencies), automatically offloading CPU-intensive hashing to `Threads.compute(...)` so virtual-thread carriers are never blocked.

| Environment Variable | Default (Production) | Default (`testing`) | Description |
|---|---|---|---|
| `HASH_DRIVER` | `bcrypt` | `bcrypt` | `bcrypt` or `argon2id` |
| `BCRYPT_ROUNDS` | `12` | `4` | Bcrypt cost factor (valid range enforced at boot) |
| `ARGON2_MEMORY` | `65536` (64 MiB) | `1024` (1 MiB) | Argon2id memory in KiB |
| `ARGON2_TIME` | `3` | `1` | Argon2id iteration count |
| `ARGON2_THREADS` | `1` | `1` | Argon2id parallelism lanes |

`Hash.check(...)` inspects the stored hash prefix automatically, so switching `HASH_DRIVER` from `bcrypt` to `argon2id` requires **no password resets**: existing bcrypt hashes continue to verify, and `Hash.needsRehash(storedHash)` (called automatically by `Auth.validate(...)`) flags them for transparent upgrade on next login.

Java 27 also ships redacted `Password` and `PasswordHash` value records whose `toString()` prints `[redacted]` and which Jackson refuses to serialize to JSON, plus `Hash.passwordRule()` to validate bcrypt's 72-byte UTF-8 limit in form requests.

### TypeScript (`Hasher` in `@tarvajs/security`)

TypeScript's `Hasher` is dual-runtime aware:

- On **Bun**, `Hasher.hash(...)` uses native Zig `Bun.password` (`argon2id`).
- On **Node.js**, `Hasher.hash(...)` uses built-in `node:crypto.scrypt` (`$tarva-scrypt$v=1$...`).
- `Hasher.verify(...)` verifies `$tarva-scrypt$v=1$` hashes identically on both Node.js and Bun, and delegates Argon2id/bcrypt hashes to `Bun.password.verify` on Bun.

:::tabs
```java Java 27
import dev.tarva.hash.Hash;
import dev.tarva.hash.Password;
import dev.tarva.hash.PasswordHash;

// Hash a plaintext password (returns redacted PasswordHash):
PasswordHash hashed = Hash.make("correct-horse-battery-staple");
String stored = hashed.value(); // $2b$12$... or $argon2id$v=19$...

// Verify against either bcrypt or Argon2id transparently:
boolean ok = Hash.check("correct-horse-battery-staple", stored);

// Detect outdated algorithm or cost parameters:
if (ok && Hash.needsRehash(stored)) {
    PasswordHash upgraded = Hash.make("correct-horse-battery-staple");
    users.updatePassword(userId, upgraded.value());
}

// Wrap plaintext passwords safely (toString() -> "Password([redacted])", refuses JSON):
Password secretInput = Password.of(rawPassword);
PasswordHash fromWrapped = Hash.make(secretInput);
```
```ts TypeScript
import { Hasher } from "@tarvajs/security";

const stored = await Hasher.hash("correct-horse-battery-staple");
const ok     = await Hasher.verify("correct-horse-battery-staple", stored);
```
:::

## Signed URLs

Generate tamper-proof, optionally expiring links (for file downloads, unsubscribe links, or email verification) signed with HMAC-SHA256.

:::tabs
```java Java 27
import dev.tarva.http.HttpException;
import dev.tarva.http.Request;
import dev.tarva.routing.Urls;
import java.time.Duration;

// Permanent signed route URL (signed with APP_KEY; verifies against APP_PREVIOUS_KEYS too):
String unsubscribeUrl = Urls.signedRoute("newsletter.unsubscribe", "user", userId);

// Temporary signed route URL valid for 30 minutes:
String downloadUrl = Urls.temporarySignedRoute(
    "exports.download", Duration.ofMinutes(30), "id", exportId);

// Validate inside the target route handler:
router.get("/exports/{id}/download", (Request req) -> {
    if (!Urls.hasValidSignature(req)) {
        throw new HttpException(403, "Invalid or expired download link.");
    }
    return exports.stream(req.param("id"));
}).name("exports.download");
```
```ts TypeScript
import { SignedUrl } from "@tarvajs/security";

// Permanent signed URL:
const unsubscribeUrl = SignedUrl.sign(
  `https://app.tarva.dev/newsletter/unsubscribe/${userId}`,
  appKey,
);

// Temporary signed URL valid for 30 minutes:
const downloadUrl = SignedUrl.sign(
  `https://app.tarva.dev/exports/${exportId}/download`,
  appKey,
  new Date(Date.now() + 30 * 60 * 1000),
);

// Validate inside the handler (throws 403 Forbidden if invalid or expired):
router.get("/exports/:id/download", (req) => {
  const target = req.rawQuery ? `${req.path}?${req.rawQuery}` : req.path;
  SignedUrl.assertValid(target, appKey);
  return exports.stream(req.param("id"));
});
```
:::
