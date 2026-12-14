import assert from "node:assert/strict";
import { describe, it } from "node:test";
import { ValidationException } from "@seroni/core";
import { Schema } from "@seroni/database";
import { openSqlite } from "@seroni/runtime";
import { Rules, validate, validateAsync } from "@seroni/security";

describe("@seroni/security — Full Validation Rules Catalog & Async DB Rules", () => {
  it("validates string, network, format, date, numeric, conditional, array, and transform rules", () => {
    const out = validate(
      {
        slug: "seroni-v1",
        email: "  Andrew@Logres.IO ",
        website: "https://seroni.logres.io",
        id: "550e8400-e29b-41d4-a716-446655440000",
        ulid: "01ARZ3NDEKTSV4RRFFQ69G5FAV",
        ip: "192.168.1.10",
        mac: "00:1A:2B:3C:4D:5E",
        color: "#2563EB",
        tz: "Europe/London",
        meta: '{"a":1}',
        b64: "aGVsbG8=",
        pin: "123456",
        terms: "yes",
        password: "secret-password",
        password_confirmation: "secret-password",
        tags: ["java", "ts"],
        score: "85",
        when: "2026-12-20T00:00:00Z",
        kind: "paid",
        coupon: "SAVE20",
      },
      {
        slug: Rules.alphaDash(),
        email: Rules.email(),
        website: Rules.url(["https"]),
        id: Rules.uuid(),
        ulid: Rules.ulid(),
        ip: Rules.ipv4(),
        mac: Rules.macAddress(),
        color: Rules.hexColor(),
        tz: Rules.timezone(),
        meta: Rules.json(),
        b64: Rules.base64(),
        pin: Rules.digits(6),
        terms: Rules.accepted(),
        password: Rules.confirmed(),
        tags: Rules.array(Rules.alpha(), { min: 1, max: 5 }),
        score: Rules.between(0, 100),
        when: Rules.date({ after: "2026-12-01T00:00:00Z" }),
        coupon: Rules.requiredIf("kind", "paid", Rules.string({ min: 3 })),
      },
    );

    assert.equal(out.email, "andrew@logres.io");
    assert.equal(out.terms, true);
    assert.equal(out.score, 85);
    assert.deepEqual(out.tags, ["java", "ts"]);

    assert.throws(
      () =>
        validate(
          { email: "bad", password: "a", password_confirmation: "b" },
          { email: Rules.email(), password: Rules.confirmed() },
          { messages: { email: "Custom email msg" } },
        ),
      (err: unknown) => {
        assert.ok(err instanceof ValidationException);
        assert.equal(err.errors["email"]?.[0], "Custom email msg");
        assert.ok(err.errors["password"]?.[0]?.includes("confirmation"));
        return true;
      },
    );
  });

  it("enforces async database unique (with ignoreId) and exists rules on SQLite", async () => {
    const db = await openSqlite(":memory:");
    try {
      const schema = new Schema(db);
      await schema.create("orgs", (t) => {
        t.id();
        t.string("name");
      });
      await schema.create("members", (t) => {
        t.id();
        t.integer("org_id");
        t.string("email").unique();
      });

      const orgId = await db.table("orgs").insertGetId({ name: "Logres" });
      const memberId = await db.table("members").insertGetId({ org_id: orgId, email: "taken@logres.io" });

      // Duplicate fails unique
      await assert.rejects(
        () =>
          validateAsync(
            { org_id: orgId, email: "taken@logres.io" },
            {
              org_id: Rules.exists(db, "orgs", "id"),
              email: Rules.unique(db, "members", "email"),
            },
          ),
        (err: unknown) => err instanceof ValidationException && Boolean(err.errors["email"]),
      );

      // Same row ignored passes unique
      const ok = await validateAsync(
        { org_id: orgId, email: "taken@logres.io" },
        {
          org_id: Rules.exists(db, "orgs", "id"),
          email: Rules.unique(db, "members", "email", { ignoreId: memberId }),
        },
      );
      assert.equal(ok.email, "taken@logres.io");

      // Missing org fails exists
      await assert.rejects(
        () =>
          validateAsync(
            { org_id: 9999 },
            { org_id: Rules.exists(db, "orgs", "id") },
          ),
        (err: unknown) => err instanceof ValidationException && Boolean(err.errors["org_id"]),
      );
    } finally {
      await db.close();
    }
  });
});
