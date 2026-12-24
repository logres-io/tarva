---
title: Two-Factor Auth (TOTP)
lead: RFC 6238 TOTP authenticator codes, encrypted secret storage, single-use recovery codes, session challenge helpers, and RequireTwoFactor middleware.
---

## Overview

Tarva ships zero-dependency **RFC 6238 TOTP** (`HMAC-SHA1`, 6 digits, 30-second time step, ±1-step drift window) across both Java 27 (`dev.tarva.auth.Totp`, `TwoFactor`, `RequireTwoFactor`) and TypeScript (`Totp`, `TwoFactor`, `requireTwoFactor` in `@tarvajs/security`), compatible with 1Password, Google Authenticator, Microsoft Authenticator, and Authy.

## Generating Secrets & `otpauth://` Provisioning URIs

Enrollment starts by generating a 160-bit Base32 shared secret, building a standard `otpauth://totp/...` provisioning URI (which your UI renders as a QR code), and generating single-use backup recovery codes.

:::tabs
```java Java 27
import dev.tarva.auth.Totp;
import java.util.List;

// 160-bit Base32 shared secret:
String secret = Totp.generateSecret();

// Standard otpauth:// URI for authenticator apps:
String uri = Totp.provisioningUri("Tarva", user.email(), secret);
// otpauth://totp/Tarva:ada%40example.com?secret=...&issuer=Tarva&algorithm=SHA1&digits=6&period=30

// Single-use recovery codes (format: ABCD-EFGH-IJKL):
List<String> recoveryCodes = Totp.generateRecoveryCodes(8);
```
```ts TypeScript
import { Totp } from "@tarvajs/security";

// 160-bit Base32 shared secret (default 20 bytes):
const secret = Totp.generateSecret();

// Standard otpauth:// URI for authenticator apps:
const uri = Totp.otpauthUri("Tarva", user.email, secret);
// otpauth://totp/Tarva:ada%40example.com?secret=...&issuer=Tarva&digits=6&period=30

// Single-use recovery codes (format: XXXXX-XXXXX):
const recoveryCodes = Totp.generateRecoveryCodes(8);
```
:::

## Encrypting Secrets & Hashing Recovery Codes at Rest

Never store raw TOTP secrets or plaintext recovery codes in your database:

- **TOTP secrets** must be reversible (to compute expected codes), so encrypt them with `Crypt.encryptString(...)` (Java) or `Encrypter.encrypt(...)` (TypeScript) backed by `APP_KEY`.
- **Recovery codes** are single-use secrets and only need verification, so persist **SHA-256 hashes** at rest (`TwoFactor.hashRecoveryCodes(...)` in Java; `sha256Hex(...)` in TypeScript) and display the plaintext list to the user exactly once during enrollment.

:::tabs
```java Java 27
import dev.tarva.auth.Totp;
import dev.tarva.auth.TwoFactor;
import dev.tarva.crypt.Crypt;
import java.util.List;

// Encrypt the TOTP shared secret before saving to the users table:
String encryptedSecret = Crypt.encryptString(secret);

// Hash recovery codes with SHA-256 (normalized uppercase & trimmed):
List<String> plainCodes = Totp.generateRecoveryCodes(8);
List<String> hashedCodes = TwoFactor.hashRecoveryCodes(plainCodes);

users.saveTwoFactorEnrollment(user.id(), encryptedSecret, hashedCodes);
// Show `uri` (as QR code) and `plainCodes` to the user once.
```
```ts TypeScript
import { Encrypter, Totp, sha256Hex } from "@tarvajs/security";

const encrypter = new Encrypter(process.env.APP_KEY!);

// Encrypt the TOTP shared secret before persisting:
const encryptedSecret = encrypter.encrypt(secret);

// Hash recovery codes with SHA-256 (normalized uppercase & trimmed):
const plainCodes = Totp.generateRecoveryCodes(8);
const hashedCodes = plainCodes.map((c) => sha256Hex(c.trim().toUpperCase()));

await users.saveTwoFactorEnrollment(user.id, encryptedSecret, hashedCodes);
// Show `uri` (as QR code) and `plainCodes` to the user once.
```
:::

## Verifying TOTP Codes & Drift Window

Both runtimes perform **constant-time comparison** across a configurable drift window (`windowSteps = 1` by default, accepting the previous 30-second step, current step, and next step to tolerate minor clock skew). TypeScript also strips embedded spaces (e.g. `"123 456"`) and lets you customize `stepSeconds` and `digits`.

:::tabs
```java Java 27
import dev.tarva.auth.Totp;
import java.time.InstantSource;

String secret = Crypt.decryptString(user.twoFactorSecretEncrypted());

// Default ±1 step (30s before / current / 30s after):
boolean valid = Totp.verify(secret, submittedCode.strip(), clock);

// Explicit drift window (e.g., ±2 steps = ±60 seconds):
boolean relaxed = Totp.verify(secret, submittedCode.strip(), clock, 2);

// Compute the exact code for a specific Instant (useful in tests):
String expected = Totp.codeAt(secret, clock.instant());
```
```ts TypeScript
import { Totp } from "@tarvajs/security";

const secret = encrypter.decrypt(user.twoFactorSecretEncrypted);

// Default ±1 step using the active Application clock (or system Date):
const valid = Totp.verify(secret, submittedCode);

// Explicit timestamp and ±2 step drift window:
const relaxed = Totp.verify(secret, submittedCode, new Date(), 2);

// Compute the exact code for a specific Date (useful in tests):
const expected = Totp.codeAt(secret, new Date());
```
:::

## Completing the 2FA Challenge Flow

Once a user authenticates with their primary credentials, mark the session verified after they submit either a valid TOTP code or a single-use recovery code.

- **Java 27 (`TwoFactor`):** `TwoFactor.verifyChallenge(session, secret, code, clock)` verifies the TOTP code and records `_two_factor_verified_at` in the session in one call. `TwoFactor.consumeRecoveryCode(session, code, hashedCodes, clock)` verifies in constant time, marks the session verified, and returns the updated list of remaining hashes (or `null` if invalid) so you can persist the removal. Call `TwoFactor.forget(session)` when disabling or re-enrolling 2FA.
- **TypeScript (`TwoFactor`):** Call `TwoFactor.markConfirmed(session)` after `Totp.verify(...)` or recovery code verification, check with `TwoFactor.isConfirmed(session, maxAgeSeconds?)`, and clear with `TwoFactor.clear(session)`.

:::tabs
```java Java 27
import dev.tarva.auth.Auth;
import dev.tarva.auth.TwoFactor;
import dev.tarva.crypt.Crypt;
import dev.tarva.foundation.Current;
import dev.tarva.foundation.Redirect;
import dev.tarva.http.Request;
import dev.tarva.http.Response;
import dev.tarva.validation.ValidationException;
import java.util.List;

Response verifyTwoFactor(Request req) {
    User user = Auth.requireUser(User.class);
    var clock = Current.app().clock();
    TwoFactorInput input = req.validate(TwoFactorInput.class);
    String totpCode = input.code();
    String recoveryCode = input.recoveryCode();

    if (totpCode != null && !totpCode.isBlank()) {
        String secret = Crypt.decryptString(user.twoFactorSecretEncrypted());
        if (!TwoFactor.verifyChallenge(req.session(), secret, totpCode, clock)) {
            throw ValidationException.withMessages("code", "Invalid authentication code.");
        }
        return Auth.redirectIntended("/dashboard");
    }

    if (recoveryCode != null && !recoveryCode.isBlank()) {
        List<String> remaining = TwoFactor.consumeRecoveryCode(
            req.session(), recoveryCode, user.recoveryCodeHashes(), clock);
        if (remaining == null) {
            throw ValidationException.withMessages("recovery_code", "Invalid recovery code.");
        }
        users.updateRecoveryCodeHashes(user.id(), remaining);
        return Auth.redirectIntended("/dashboard");
    }

    throw ValidationException.withMessages("code", "Enter a TOTP or recovery code.");
}
```
```ts TypeScript
import { Redirect, type TarvaRequest } from "@tarvajs/core";
import { Auth, Session, Totp, TwoFactor, constantTimeEquals, sha256Hex } from "@tarvajs/security";

async function verifyTwoFactor(req: TarvaRequest) {
  const principal = Auth.requireCustomer();
  const user = await users.findByIdOrFail(principal.id);
  const { code, recovery_code } = req.form();

  if (code) {
    const secret = encrypter.decrypt(user.twoFactorSecretEncrypted);
    if (!Totp.verify(secret, String(code))) {
      return Redirect.to("/two-factor-challenge").withErrors({ code: "Invalid authentication code." });
    }
    TwoFactor.markConfirmed();
    return auth.redirectIntended(req, "/dashboard");
  }

  if (recovery_code) {
    const candidateHash = sha256Hex(String(recovery_code).trim().toUpperCase());
    const idx = user.recoveryCodeHashes.findIndex((h) => constantTimeEquals(h, candidateHash));
    if (idx < 0) {
      return Redirect.to("/two-factor-challenge").withErrors({ recovery_code: "Invalid recovery code." });
    }
    const remaining = user.recoveryCodeHashes.filter((_, i) => i !== idx);
    await users.updateRecoveryCodeHashes(user.id, remaining);
    TwoFactor.markConfirmed();
    return auth.redirectIntended(req, "/dashboard");
  }

  return Redirect.to("/two-factor-challenge").withErrors({ code: "Enter a TOTP or recovery code." });
}
```
:::

## Protecting Sensitive Routes (`RequireTwoFactor`)

Attach `RequireTwoFactor` (Java) or `requireTwoFactor(...)` (TypeScript) to admin panels, billing settings, or secret vaults.

- **JSON / API requests** receive `403 Forbidden`.
- **HTML browser requests** are redirected (`302`) to `/two-factor-challenge` (customizable via `.challengePath(...)` in Java or `{ redirectTo }` in TypeScript).
- In **Java 27**, `RequireTwoFactor.whenEnrolled(predicate)` only challenges users who have actually enrolled in 2FA, letting non-enrolled users pass through seamlessly (and throwing `401 Unauthorized` for guests).
- In **TypeScript**, `requireTwoFactor({ redirectTo, maxAgeSeconds })` also supports an optional `maxAgeSeconds` step-up timeout, requiring fresh re-confirmation for high-risk actions (e.g. changing payout accounts).

:::tabs
```java Java 27
import dev.tarva.auth.Authenticate;
import dev.tarva.auth.RequireTwoFactor;

RequireTwoFactor twoFactor = RequireTwoFactor
    .whenEnrolled(u -> u instanceof User user && user.hasTwoFactorEnabled())
    .challengePath("/two-factor-challenge");

router.group(sensitive -> {
    sensitive.middleware(Authenticate.INSTANCE, twoFactor);
    sensitive.get("/vault", VaultController::index);
    sensitive.post("/settings/api-keys", ApiKeyController::store);
});
```
```ts TypeScript
import { authenticate, requireTwoFactor } from "@tarvajs/security";

router.group((sensitive) => {
  sensitive.middleware(
    authenticate(auth),
    requireTwoFactor({
      redirectTo: "/two-factor-challenge",
      maxAgeSeconds: 1_800, // require confirmation within the last 30 minutes
    }),
  );
  sensitive.get("/vault", VaultController.index);
  sensitive.post("/settings/api-keys", ApiKeyController.store);
});
```
:::

## Testing Two-Factor Flows

Use the application's deterministic clock (`MutableClock` in Java, `app.clock` in TypeScript) alongside `Totp.codeAt(...)` to test valid codes, expired windows, recovery-code single-use enforcement, and middleware redirects without flaky `Thread.sleep` calls.

:::tabs
```java Java 27
import dev.tarva.auth.Totp;
import dev.tarva.testing.MutableClock;
import dev.tarva.testing.TestClient;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;

MutableClock clock = new MutableClock(Instant.parse("2026-06-01T12:00:00Z"));
String secret = Totp.generateSecret();
// ...enroll user with Crypt.encryptString(secret)

TestClient http = TestClient.of(app).actingAs(enrolledUser);

// 1. Protected route redirects before 2FA confirmation (403 for JSON):
http.get("/vault").assertRedirect("/two-factor-challenge");
http.getJson("/vault").assertForbidden();

// 2. Submit valid TOTP code for the frozen clock:
String validCode = Totp.codeAt(secret, clock.instant());
http.postForm("/two-factor-challenge", Map.of("code", validCode)).assertRedirect("/dashboard");

// 3. Protected route now succeeds:
http.get("/vault").assertOk();

// 4. Advance clock past ±1 step window (90s) -> old code is rejected:
clock.advance(Duration.ofSeconds(90));
assertFalse(Totp.verify(secret, validCode, clock));
```
```ts TypeScript
import { TestClient } from "@tarvajs/testing";
import { Totp } from "@tarvajs/security";

const secret = Totp.generateSecret();
// ...enroll user with encrypter.encrypt(secret)

const http = TestClient.of(app).actingAs(enrolledCustomer);

// 1. Protected route redirects HTML and returns 403 for JSON:
(await http.get("/vault")).assertRedirect("/two-factor-challenge");
(await http.getJson("/vault")).assertForbidden();

// 2. Generate exact code for the app's clock and complete challenge:
const validCode = Totp.codeAt(secret, app.clock.now());
(await http.postForm("/two-factor-challenge", { code: validCode })).assertRedirect("/dashboard");

// 3. Protected route now succeeds on the same browser cookie jar:
(await http.get("/vault")).assertOk();

// 4. Codes outside the ±1 step window (90s later) are rejected:
const later = new Date(app.clock.now().getTime() + 90_000);
expect(Totp.verify(secret, validCode, later)).toBe(false);
```
:::
