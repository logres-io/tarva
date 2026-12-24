import assert from "node:assert/strict";
import { describe, it } from "node:test";
import {
  Application,
  Env,
  TarvaResponse,
  ValidationException,
} from "@tarvajs/core";
import {
  Rules,
  defineFormRequest,
  validate,
  validateAsync,
} from "@tarvajs/security";
import { TestClient } from "@tarvajs/testing";

function assertValidationFails(fn: () => unknown, field: string, pattern?: RegExp): ValidationException {
  let caught: unknown;
  try {
    fn();
  } catch (err) {
    caught = err;
  }
  assert.ok(caught instanceof ValidationException, `Expected ValidationException, got ${String(caught)}`);
  const fieldErrors = caught.errors[field];
  assert.ok(fieldErrors && fieldErrors.length > 0, `Expected validation error for field "${field}"`);
  if (pattern) {
    assert.match(fieldErrors[0]!, pattern);
  }
  return caught;
}

describe("@tarvajs/security — Validation Rules Catalog (Positive, Negative & Boundary)", () => {
  it("required accepts present values and rejects undefined, null, blank strings, and empty arrays", () => {
    assert.equal(validate({ v: "ok" }, { v: Rules.required() }).v, "ok");
    assert.equal(validate({ v: 0 }, { v: Rules.required() }).v, 0);
    assert.equal(validate({ v: false }, { v: Rules.required() }).v, false);
    assert.deepEqual(validate({ v: [1] }, { v: Rules.required() }).v, [1]);

    for (const bad of [undefined, null, "", "   ", []]) {
      assertValidationFails(() => validate({ v: bad }, { v: Rules.required() }), "v", /required/);
    }
  });

  it("string enforces type, non-empty, trim, min, max, and pattern boundaries", () => {
    const rule = Rules.string({ trim: true, min: 3, max: 5, pattern: /^[a-z]+$/ });
    assert.equal(validate({ s: "  abc  " }, { s: rule }).s, "abc");
    assert.equal(validate({ s: "abcde" }, { s: rule }).s, "abcde");

    assertValidationFails(() => validate({ s: 123 }, { s: rule }), "s", /must be a string/);
    assertValidationFails(() => validate({ s: "   " }, { s: rule }), "s", /required/);
    assertValidationFails(() => validate({ s: "ab" }, { s: rule }), "s", /at least 3/);
    assertValidationFails(() => validate({ s: "abcdef" }, { s: rule }), "s", /not exceed 5/);
    assertValidationFails(() => validate({ s: "ab1" }, { s: rule }), "s", /format is invalid/);
  });

  it("number coerces numeric strings, enforces min/max boundaries, and rejects NaN/Infinity/empty", () => {
    const rule = Rules.number({ min: 0, max: 100 });
    assert.equal(validate({ n: 0 }, { n: rule }).n, 0);
    assert.equal(validate({ n: 100 }, { n: rule }).n, 100);
    assert.equal(validate({ n: "42.5" }, { n: rule }).n, 42.5);

    assertValidationFails(() => validate({ n: -0.01 }, { n: rule }), "n", /at least 0/);
    assertValidationFails(() => validate({ n: 100.01 }, { n: rule }), "n", /not be greater than 100/);
    for (const bad of ["", "abc", NaN, Infinity, -Infinity, null, undefined]) {
      assertValidationFails(() => validate({ n: bad }, { n: rule }), "n", /must be a number/);
    }
  });

  it("number({ integer: true }) accepts integers and rejects decimals", () => {
    const rule = Rules.number({ integer: true, min: -10, max: 10 });
    assert.equal(validate({ n: -10 }, { n: rule }).n, -10);
    assert.equal(validate({ n: "7" }, { n: rule }).n, 7);
    assertValidationFails(() => validate({ n: 3.14 }, { n: rule }), "n", /must be an integer/);
    assertValidationFails(() => validate({ n: "3.14" }, { n: rule }), "n", /must be an integer/);
  });

  it("between enforces inclusive numeric min and max bounds", () => {
    const rule = Rules.between(10, 20);
    assert.equal(validate({ n: 10 }, { n: rule }).n, 10);
    assert.equal(validate({ n: 20 }, { n: rule }).n, 20);
    assertValidationFails(() => validate({ n: 9 }, { n: rule }), "n");
    assertValidationFails(() => validate({ n: 21 }, { n: rule }), "n");
  });

  it("boolean coerces booleans, 0/1, and 'true'/'false'/'0'/'1' and rejects other inputs", () => {
    for (const truthy of [true, "true", "1", 1]) {
      assert.equal(validate({ b: truthy }, { b: Rules.boolean() }).b, true);
    }
    for (const falsy of [false, "false", "0", 0]) {
      assert.equal(validate({ b: falsy }, { b: Rules.boolean() }).b, false);
    }
    for (const bad of ["yes", "no", 2, "", null, undefined]) {
      assertValidationFails(() => validate({ b: bad }, { b: Rules.boolean() }), "b");
    }
  });

  it("accepted accepts consent values and rejects false/no/0/empty", () => {
    for (const ok of [true, "yes", "on", "1", 1, "true"]) {
      assert.equal(validate({ tos: ok }, { tos: Rules.accepted() }).tos, true);
    }
    for (const bad of [false, "no", "off", "0", 0, "", "maybe"]) {
      assertValidationFails(() => validate({ tos: bad }, { tos: Rules.accepted() }), "tos", /accepted/);
    }
  });

  it("declined accepts rejection values and rejects true/yes/1/empty", () => {
    for (const ok of [false, "no", "off", "0", 0, "false"]) {
      assert.equal(validate({ opt: ok }, { opt: Rules.declined() }).opt, false);
    }
    for (const bad of [true, "yes", "on", "1", 1, "", "nah"]) {
      assertValidationFails(() => validate({ opt: bad }, { opt: Rules.declined() }), "opt", /declined/);
    }
  });

  it("email normalizes valid addresses and rejects malformed ones", () => {
    assert.equal(validate({ e: "  Ada@Example.TEST " }, { e: Rules.email() }).e, "ada@example.test");
    for (const bad of ["plain", "a@b", "a b@example.com", "@example.com", "a@", 42]) {
      assertValidationFails(() => validate({ e: bad }, { e: Rules.email() }), "e", /email/);
    }
  });

  it("url accepts http/https and rejects javascript:, data:, file:, and invalid URLs", () => {
    assert.equal(validate({ u: "https://tarva.dev/docs" }, { u: Rules.url() }).u, "https://tarva.dev/docs");
    assert.equal(validate({ u: "http://localhost:8000" }, { u: Rules.url() }).u, "http://localhost:8000");
    assert.equal(validate({ u: "mailto:hi@tarva.dev" }, { u: Rules.url(["mailto"]) }).u, "mailto:hi@tarva.dev");

    for (const bad of [
      "javascript:alert(1)",
      "JAVASCRIPT:alert(1)",
      "data:text/html,<script>alert(1)</script>",
      "file:///etc/passwd",
      "ftp://example.com",
      "not-a-url",
      123,
    ]) {
      assertValidationFails(() => validate({ u: bad }, { u: Rules.url() }), "u");
    }
  });

  it("uuid accepts valid UUIDs and rejects malformed versions/variants/lengths", () => {
    const v4 = "550e8400-e29b-41d4-a716-446655440000";
    const v7 = "0190a1b2-c3d4-7e5f-8a9b-0123456789ab";
    assert.equal(validate({ id: v4 }, { id: Rules.uuid() }).id, v4);
    assert.equal(validate({ id: v7 }, { id: Rules.uuid() }).id, v7);

    for (const bad of [
      "550e8400-e29b-01d4-a716-446655440000", // version 0
      "550e8400-e29b-41d4-0716-446655440000", // variant 0
      "550e8400e29b41d4a716446655440000", // missing dashes
      "not-a-uuid",
    ]) {
      assertValidationFails(() => validate({ id: bad }, { id: Rules.uuid() }), "id", /UUID/);
    }
  });

  it("ulid accepts Crockford Base32 ULIDs and rejects I, L, O, U and overflow timestamps", () => {
    const valid = "01ARZ3NDEKTSV4RRFFQ69G5FAV";
    assert.equal(validate({ id: valid }, { id: Rules.ulid() }).id, valid);

    for (const bad of [
      "01ARZ3NDEKTSV4RRFFQ69G5FAI", // contains I
      "01ARZ3NDEKTSV4RRFFQ69G5FAL", // contains L
      "01ARZ3NDEKTSV4RRFFQ69G5FAO", // contains O
      "01ARZ3NDEKTSV4RRFFQ69G5FAU", // contains U
      "81ARZ3NDEKTSV4RRFFQ69G5FAV", // leading char > 7
      "01ARZ3NDEKTSV4RRFFQ69G5FA", // 25 chars (too short)
    ]) {
      assertValidationFails(() => validate({ id: bad }, { id: Rules.ulid() }), "id", /ULID/);
    }
  });

  it("ipv4 accepts valid boundary octets and rejects out-of-range octets like 999.0.0.1", () => {
    assert.equal(validate({ ip: "0.0.0.0" }, { ip: Rules.ipv4() }).ip, "0.0.0.0");
    assert.equal(validate({ ip: "255.255.255.255" }, { ip: Rules.ipv4() }).ip, "255.255.255.255");
    assert.equal(validate({ ip: "192.168.1.42" }, { ip: Rules.ipv4() }).ip, "192.168.1.42");

    for (const bad of ["999.0.0.1", "256.1.1.1", "1.2.3", "1.2.3.4.5", "::1", "example.com"]) {
      assertValidationFails(() => validate({ ip: bad }, { ip: Rules.ipv4() }), "ip", /IPv4/);
    }
  });

  it("ipv6 accepts valid IPv6 addresses and rejects IPv4 and invalid hex", () => {
    const full = "2001:0db8:85a3:0000:0000:8a2e:0370:7334";
    assert.equal(validate({ ip: full }, { ip: Rules.ipv6() }).ip, full);
    assert.equal(validate({ ip: "::1" }, { ip: Rules.ipv6() }).ip, "::1");
    assert.equal(validate({ ip: "::" }, { ip: Rules.ipv6() }).ip, "::");

    for (const bad of ["127.0.0.1", "2001:0db8:zzzz:0000:0000:8a2e:0370:7334", "not-ipv6"]) {
      assertValidationFails(() => validate({ ip: bad }, { ip: Rules.ipv6() }), "ip", /IPv6/);
    }
  });

  it("ip accepts both IPv4 and IPv6 and rejects invalid addresses", () => {
    assert.equal(validate({ ip: "10.0.0.1" }, { ip: Rules.ip() }).ip, "10.0.0.1");
    assert.equal(validate({ ip: "::1" }, { ip: Rules.ip() }).ip, "::1");
    assertValidationFails(() => validate({ ip: "999.0.0.1" }, { ip: Rules.ip() }), "ip");
    assertValidationFails(() => validate({ ip: "localhost" }, { ip: Rules.ip() }), "ip");
  });

  it("macAddress accepts colon and hyphen forms and rejects malformed addresses", () => {
    assert.equal(validate({ m: "00:1A:2B:3C:4D:5E" }, { m: Rules.macAddress() }).m, "00:1A:2B:3C:4D:5E");
    assert.equal(validate({ m: "aa-bb-cc-dd-ee-ff" }, { m: Rules.macAddress() }).m, "aa-bb-cc-dd-ee-ff");

    for (const bad of ["00:1A:2B:3C:4D", "00:1A:2B:3C:4D:5G", "001A2B3C4D5E"]) {
      assertValidationFails(() => validate({ m: bad }, { m: Rules.macAddress() }), "m", /MAC/);
    }
  });

  it("hexColor accepts 3/4/6/8-digit hex colors and rejects invalid formats", () => {
    for (const ok of ["#fff", "#ffff", "#0f766e", "#0f766ecc"]) {
      assert.equal(validate({ c: ok }, { c: Rules.hexColor() }).c, ok);
    }
    for (const bad of ["fff", "#12", "#12345", "#gggggg"]) {
      assertValidationFails(() => validate({ c: bad }, { c: Rules.hexColor() }), "c");
    }
  });

  it("json accepts valid JSON strings and rejects syntax errors and non-strings", () => {
    assert.equal(validate({ j: '{"a":1}' }, { j: Rules.json() }).j, '{"a":1}');
    assert.equal(validate({ j: "[1,2,3]" }, { j: Rules.json() }).j, "[1,2,3]");
    assertValidationFails(() => validate({ j: "{bad" }, { j: Rules.json() }), "j", /JSON/);
    assertValidationFails(() => validate({ j: { a: 1 } }, { j: Rules.json() }), "j", /JSON/);
  });

  it("base64 accepts properly padded base64 and rejects invalid padding or length", () => {
    assert.equal(validate({ b: "SGVsbG8=" }, { b: Rules.base64() }).b, "SGVsbG8=");
    assert.equal(validate({ b: "YQ==" }, { b: Rules.base64() }).b, "YQ==");
    assert.equal(validate({ b: "YWJj" }, { b: Rules.base64() }).b, "YWJj");

    for (const bad of ["", "abc", "a===", "a=b=", "====", "SGVs!G8=", 123]) {
      assertValidationFails(() => validate({ b: bad }, { b: Rules.base64() }), "b", /base64/);
    }
  });

  it("timezone accepts valid IANA timezones and rejects unknown zones", () => {
    assert.equal(validate({ tz: "UTC" }, { tz: Rules.timezone() }).tz, "UTC");
    assert.equal(validate({ tz: "Africa/Johannesburg" }, { tz: Rules.timezone() }).tz, "Africa/Johannesburg");
    assertValidationFails(() => validate({ tz: "Mars/Phobos" }, { tz: Rules.timezone() }), "tz", /timezone/);
    assertValidationFails(() => validate({ tz: 123 }, { tz: Rules.timezone() }), "tz", /timezone/);
  });

  it("alpha accepts ASCII letters only and rejects digits, spaces, and punctuation", () => {
    assert.equal(validate({ s: "Tarva" }, { s: Rules.alpha() }).s, "Tarva");
    for (const bad of ["Tarva1", "Tar va", "tarva-ts", ""]) {
      assertValidationFails(() => validate({ s: bad }, { s: Rules.alpha() }), "s");
    }
  });

  it("alphaNum accepts letters and digits and rejects symbols and spaces", () => {
    assert.equal(validate({ s: "Tarva2026" }, { s: Rules.alphaNum() }).s, "Tarva2026");
    for (const bad of ["tarva-2026", "tarva_2026", "tarva 1", ""]) {
      assertValidationFails(() => validate({ s: bad }, { s: Rules.alphaNum() }), "s");
    }
  });

  it("alphaDash accepts letters, digits, hyphens, and underscores only", () => {
    assert.equal(validate({ s: "tarva_app-01" }, { s: Rules.alphaDash() }).s, "tarva_app-01");
    for (const bad of ["tarva.app", "tarva app", "tarva/app", ""]) {
      assertValidationFails(() => validate({ s: bad }, { s: Rules.alphaDash() }), "s");
    }
  });

  it("ascii accepts 7-bit ASCII and rejects non-ASCII Unicode", () => {
    assert.equal(validate({ s: "Hello ~!@#" }, { s: Rules.ascii() }).s, "Hello ~!@#");
    assertValidationFails(() => validate({ s: "café" }, { s: Rules.ascii() }), "s");
    assertValidationFails(() => validate({ s: "hello 🚀" }, { s: Rules.ascii() }), "s");
  });

  it("lowercase accepts lowercase strings and rejects uppercase characters", () => {
    assert.equal(validate({ s: "tarva-123" }, { s: Rules.lowercase() }).s, "tarva-123");
    assertValidationFails(() => validate({ s: "Tarva" }, { s: Rules.lowercase() }), "s", /lowercase/);
    assertValidationFails(() => validate({ s: 123 }, { s: Rules.lowercase() }), "s", /lowercase/);
  });

  it("uppercase accepts uppercase strings and rejects lowercase characters", () => {
    assert.equal(validate({ s: "TARVA-123" }, { s: Rules.uppercase() }).s, "TARVA-123");
    assertValidationFails(() => validate({ s: "TARVa" }, { s: Rules.uppercase() }), "s", /uppercase/);
    assertValidationFails(() => validate({ s: 123 }, { s: Rules.uppercase() }), "s", /uppercase/);
  });

  it("startsWith validates prefix match against an allowlist", () => {
    const rule = Rules.startsWith(["pk_", "sk_"]);
    assert.equal(validate({ k: "pk_live_1" }, { k: rule }).k, "pk_live_1");
    assert.equal(validate({ k: "sk_test_1" }, { k: rule }).k, "sk_test_1");
    assertValidationFails(() => validate({ k: "rk_1" }, { k: rule }), "k", /start with/);
  });

  it("endsWith validates suffix match against an allowlist", () => {
    const rule = Rules.endsWith([".png", ".jpg"]);
    assert.equal(validate({ f: "logo.png" }, { f: rule }).f, "logo.png");
    assertValidationFails(() => validate({ f: "shell.php" }, { f: rule }), "f", /end with/);
  });

  it("doesntStartWith rejects forbidden prefixes and accepts others", () => {
    const rule = Rules.doesntStartWith(["admin_", "sys_"]);
    assert.equal(validate({ u: "user_1" }, { u: rule }).u, "user_1");
    assertValidationFails(() => validate({ u: "admin_root" }, { u: rule }), "u", /must not start/);
  });

  it("doesntEndWith rejects forbidden suffixes and accepts others", () => {
    const rule = Rules.doesntEndWith([".exe", ".sh"]);
    assert.equal(validate({ f: "report.pdf" }, { f: rule }).f, "report.pdf");
    assertValidationFails(() => validate({ f: "drop.sh" }, { f: rule }), "f", /must not end/);
  });

  it("digits enforces exact digit count and rejects signs, decimals, and wrong lengths", () => {
    assert.equal(validate({ pin: "0429" }, { pin: Rules.digits(4) }).pin, "0429");
    assert.equal(validate({ pin: 1234 }, { pin: Rules.digits(4) }).pin, "1234");

    for (const bad of ["123", "12345", "-123", "12.3", "123a", null, undefined]) {
      assertValidationFails(() => validate({ pin: bad }, { pin: Rules.digits(4) }), "pin", /4 digits/);
    }
  });

  it("digitsBetween enforces inclusive min/max digit length boundaries", () => {
    const rule = Rules.digitsBetween(3, 5);
    assert.equal(validate({ code: "123" }, { code: rule }).code, "123");
    assert.equal(validate({ code: "12345" }, { code: rule }).code, "12345");

    for (const bad of ["12", "123456", "12a", "-123"]) {
      assertValidationFails(() => validate({ code: bad }, { code: rule }), "code", /between 3 and 5/);
    }
  });

  it("oneOf accepts allowed string literals and rejects others", () => {
    const rule = Rules.oneOf(["draft", "published", "archived"] as const);
    assert.equal(validate({ status: "published" }, { status: rule }).status, "published");
    assertValidationFails(() => validate({ status: "deleted" }, { status: rule }), "status", /must be one of/);
    assertValidationFails(() => validate({ status: 1 }, { status: rule }), "status");
  });

  it("notIn rejects disallowed strings and accepts allowed ones", () => {
    const rule = Rules.notIn(["root", "admin", "system"]);
    assert.equal(validate({ slug: "billing" }, { slug: rule }).slug, "billing");
    assertValidationFails(() => validate({ slug: "admin" }, { slug: rule }), "slug", /invalid/);
  });

  it("date enforces strict before and after boundaries and rejects unparseable dates", () => {
    const rule = Rules.date({ after: "2026-01-01T00:00:00Z", before: "2026-12-31T00:00:00Z" });
    const mid = validate({ d: "2026-06-15T00:00:00Z" }, { d: rule }).d;
    assert.equal(mid.toISOString(), "2026-06-15T00:00:00.000Z");

    // Equal to boundary must fail strict before/after
    assertValidationFails(() => validate({ d: "2026-01-01T00:00:00Z" }, { d: rule }), "d", /after/);
    assertValidationFails(() => validate({ d: "2026-12-31T00:00:00Z" }, { d: rule }), "d", /before/);
    assertValidationFails(() => validate({ d: "not-a-date" }, { d: rule }), "d", /valid date/);
  });

  it("confirmed matches default _confirmation field and custom confirmation field", () => {
    assert.equal(
      validate(
        { password: "secret", password_confirmation: "secret" },
        { password: Rules.confirmed() },
      ).password,
      "secret",
    );
    assertValidationFails(
      () => validate({ password: "secret", password_confirmation: "nope" }, { password: Rules.confirmed() }),
      "password",
      /confirmation/,
    );
    assert.equal(
      validate({ pin: "9999", pin_verify: "9999" }, { pin: Rules.confirmed("pin_verify") }).pin,
      "9999",
    );
  });

  it("same requires strict equality with another field", () => {
    assert.equal(validate({ a: "x", b: "x" }, { b: Rules.same("a") }).b, "x");
    assertValidationFails(() => validate({ a: "x", b: "y" }, { b: Rules.same("a") }), "b", /must match a/);
  });

  it("different requires strict inequality with another field", () => {
    assert.equal(validate({ oldPw: "a", newPw: "b" }, { newPw: Rules.different("oldPw") }).newPw, "b");
    assertValidationFails(
      () => validate({ oldPw: "a", newPw: "a" }, { newPw: Rules.different("oldPw") }),
      "newPw",
      /must be different/,
    );
  });

  it("prohibited allows absent/blank values and rejects any present value", () => {
    assert.equal(validate({}, { role: Rules.prohibited() }).role, undefined);
    assert.equal(validate({ role: "" }, { role: Rules.prohibited() }).role, undefined);
    assert.equal(validate({ role: null }, { role: Rules.prohibited() }).role, undefined);
    assertValidationFails(() => validate({ role: "admin" }, { role: Rules.prohibited() }), "role", /prohibited/);
  });

  it("requiredIf enforces presence only when target field equals expected value", () => {
    const schema = {
      type: Rules.oneOf(["personal", "company"] as const),
      vat: Rules.requiredIf("type", "company", Rules.string({ min: 4 })),
    };
    assert.equal(validate({ type: "personal" }, schema).vat, undefined);
    assert.equal(validate({ type: "company", vat: "ZA1234" }, schema).vat, "ZA1234");
    assertValidationFails(() => validate({ type: "company" }, schema), "vat", /required when type/);
    assertValidationFails(() => validate({ type: "personal", vat: "Z1" }, schema), "vat", /at least 4/);
  });

  it("requiredWith enforces presence when any sibling field is present", async () => {
    const schema = {
      street: Rules.optional(Rules.string()),
      city: Rules.requiredWith(["street"], Rules.string({ min: 2 })),
    };
    assert.equal((await validateAsync({}, schema)).city, undefined);
    assert.equal((await validateAsync({ street: "1 Main", city: "Cape Town" }, schema)).city, "Cape Town");
    await assert.rejects(
      () => validateAsync({ street: "1 Main" }, schema),
      (err: unknown) => err instanceof ValidationException && Boolean(err.errors["city"]),
    );
  });

  it("array validates array type, min/max item boundaries, and item rules", () => {
    const rule = Rules.array(Rules.number({ integer: true, min: 1 }), { min: 1, max: 3 });
    assert.deepEqual(validate({ ids: [1, "2", 3] }, { ids: rule }).ids, [1, 2, 3]);

    assertValidationFails(() => validate({ ids: "1,2" }, { ids: rule }), "ids", /must be an array/);
    assertValidationFails(() => validate({ ids: [] }, { ids: rule }), "ids", /at least 1/);
    assertValidationFails(() => validate({ ids: [1, 2, 3, 4] }, { ids: rule }), "ids", /more than 3/);
    assertValidationFails(() => validate({ ids: [1, 0] }, { ids: rule }), "ids", /ids\.1/);
  });

  it("optional skips undefined/null/empty-string and validates non-empty values", async () => {
    const schema = { bio: Rules.optional(Rules.string({ min: 3 })) };
    assert.equal((await validateAsync({}, schema)).bio, undefined);
    assert.equal((await validateAsync({ bio: null }, schema)).bio, undefined);
    assert.equal((await validateAsync({ bio: "" }, schema)).bio, undefined);
    assert.equal((await validateAsync({ bio: "hello" }, schema)).bio, "hello");
    await assert.rejects(() => validateAsync({ bio: "hi" }, schema), ValidationException);
  });

  it("nullable accepts null, rejects undefined, and validates non-null values", async () => {
    const schema = { deletedBy: Rules.nullable(Rules.string({ min: 2 })) };
    assert.equal((await validateAsync({ deletedBy: null }, schema)).deletedBy, null);
    assert.equal((await validateAsync({ deletedBy: "ada" }, schema)).deletedBy, "ada");
    await assert.rejects(() => validateAsync({}, schema), ValidationException);
    await assert.rejects(() => validateAsync({ deletedBy: "a" }, schema), ValidationException);
  });

  it("transform maps valid values and preserves inner validation errors", () => {
    const rule = Rules.transform(Rules.string({ trim: true }), (s) => s.toUpperCase());
    assert.equal(validate({ code: "  za  " }, { code: rule }).code, "ZA");
    assertValidationFails(() => validate({ code: "   " }, { code: rule }), "code");
  });

  it("pipe chains multiple sync and async rules sequentially and short-circuits on first failure", async () => {
    let secondRan = false;
    const rule = Rules.pipe<string>(
      Rules.string({ trim: true, min: 3 }),
      async (val, field) => {
        secondRan = true;
        return String(val).startsWith("tarva_")
          ? { ok: true, value: String(val).toUpperCase() }
          : { ok: false, message: `${field} must start with tarva_` };
      },
    );

    await assert.rejects(() => validateAsync({ k: "ab" }, { k: rule }), ValidationException);
    assert.equal(secondRan, false);

    const out = await validateAsync({ k: "  tarva_ok  " }, { k: rule });
    assert.equal(secondRan, true);
    assert.equal(out.k, "TARVA_OK");
  });

  it("applies custom messages, attribute aliases, and named errorBag", () => {
    const err = assertValidationFails(
      () =>
        validate(
          { user_email: "bad", age: 12 },
          { user_email: Rules.email(), age: Rules.number({ min: 18 }) },
          {
            messages: { age: "Must be an adult." },
            attributes: { user_email: "work email" },
            errorBag: "signup",
          },
        ),
      "user_email",
      /work email/,
    );
    assert.equal(err.errors["age"]?.[0], "Must be an adult.");
    assert.equal(err.errorBag, "signup");
  });

  it("defineFormRequest enforces 403 unauthorized, 422 invalid, and query + form/JSON merging", async () => {
    const CreateItemRequest = defineFormRequest({
      authorize: (req) => req.header("x-role") === "editor",
      rules: {
        tenant: Rules.alphaDash(),
        title: Rules.string({ min: 3 }),
        count: Rules.number({ integer: true, min: 1 }),
      },
      attributes: { title: "item title" },
    });

    const app = Application.configure(Env.of({ APP_ENV: "testing" }))
      .withRouting((r) => {
        r.post("/api/items", async (req) => {
          const data = await CreateItemRequest.validate(req);
          return TarvaResponse.json(data, 201);
        });
      })
      .build();

    const client = TestClient.of(app);

    // 403 when authorize() returns false
    (await client.postJson("/api/items?tenant=acme", { title: "Widget", count: 2 })).assertForbidden();

    // 422 when validation fails
    const invalid = await client
      .withHeader("X-Role", "editor")
      .postJson("/api/items?tenant=acme", { title: "No", count: 0 });
    invalid.assertUnprocessable();
    assert.match(invalid.json<{ errors: Record<string, string[]> }>().errors["title"]![0]!, /item title/);

    // Query + JSON merge (JSON body wins on duplicate key)
    const fromJson = await client
      .withHeader("X-Role", "editor")
      .postJson("/api/items?tenant=query_tenant&count=5", { tenant: "json_tenant", title: "Widget" });
    fromJson
      .assertCreated()
      .assertJsonPath("tenant", "json_tenant")
      .assertJsonPath("title", "Widget")
      .assertJsonPath("count", 5);

    // Query + Form merge
    const fromForm = await client
      .withHeader("X-Role", "editor")
      .postForm("/api/items?tenant=form_tenant", { title: "Gadget", count: "3" });
    fromForm
      .assertCreated()
      .assertJsonPath("tenant", "form_tenant")
      .assertJsonPath("title", "Gadget")
      .assertJsonPath("count", 3);
  });
});
