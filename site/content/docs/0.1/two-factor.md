---
title: Two-Factor Auth (TOTP)
lead: RFC 6238 TOTP authenticator codes, recovery code generation, and RequireTwoFactor session middleware.
---

## Generating & Verifying TOTP Codes

:::tabs
```java Java 27
String secret = Totp.generateSecret();
String uri = Totp.otpauthUri("Seroni", user.email(), secret);
List<String> recovery = Totp.generateRecoveryCodes(8);

if (Totp.verify(secret, submittedCode, clock)) {
    TwoFactor.markConfirmed();
}
```
```ts TypeScript
const secret = Totp.generateSecret();
const uri = Totp.otpauthUri("Seroni", user.email, secret);
const recovery = Totp.generateRecoveryCodes(8);

if (Totp.verify(secret, submittedCode)) {
  TwoFactor.markConfirmed();
}
```
:::

## Protecting Sensitive Routes

Attach `RequireTwoFactor` / `requireTwoFactor()` to admin or vault routes — returns `403` for JSON clients and redirects web sessions to `/two-factor-challenge` until confirmed.
