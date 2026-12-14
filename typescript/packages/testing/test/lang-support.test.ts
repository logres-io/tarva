import assert from "node:assert/strict";
import { describe, it } from "node:test";
import { Application, Env, SeroniResponse, Str, Time, Translator, setLocale } from "@seroni/core";
import { TestClient } from "@seroni/testing";

describe("@seroni/core — Translator (Lang), setLocale middleware, Str, and Time", () => {
  it("translates with casing replacements, fallback locales, pipe pluralization, and request-scoped locale", async () => {
    const lang = new Translator("en", "en")
      .addMessages("en", {
        welcome: "Hello :name, :Name, :NAME!",
        apples: "{0} No apples|[1,1] One apple|[2,*] :count apples",
        fallback_only: "English fallback",
      })
      .addMessages("af", {
        welcome: "Hallo :name!",
        apples: "{0} Geen appels|[1,1] Een appel|[2,*] :count appels",
      });

    assert.equal(lang.get("welcome", { name: "andrew" }), "Hello andrew, Andrew, ANDREW!");
    assert.equal(lang.choice("apples", 0), "No apples");
    assert.equal(lang.choice("apples", 1), "One apple");
    assert.equal(lang.choice("apples", 7), "7 apples");
    assert.equal(lang.get("fallback_only", undefined, "af"), "English fallback");

    const app = Application.configure(Env.of({ APP_ENV: "testing" }))
      .withMiddleware((m) => m.append(setLocale(lang, { supported: ["en", "af"] })))
      .withRouting((r) => {
        r.get("/greet", () =>
          SeroniResponse.json({
            locale: lang.getLocale(),
            msg: lang.get("welcome", { name: "Andrew" }),
          }),
        );
      })
      .build();

    const client = TestClient.of(app);
    (await client.getJson("/greet?lang=af"))
      .assertOk()
      .assertJsonPath("locale", "af")
      .assertJsonPath("msg", "Hallo Andrew!");

    (await client.withHeader("Accept-Language", "af-ZA,en;q=0.8").getJson("/greet"))
      .assertOk()
      .assertJsonPath("locale", "af");

    await app.close();
  });

  it("provides Str and Time helpers matching Seroni Java", () => {
    assert.equal(Str.slug("Seroni Java & TypeScript!"), "seroni-java-typescript");
    assert.equal(Str.snake("OrderLineItem"), "order_line_item");
    assert.equal(Str.kebab("OrderLineItem"), "order-line-item");
    assert.equal(Str.camel("order_line_item"), "orderLineItem");
    assert.equal(Str.studly("order_line_item"), "OrderLineItem");
    assert.equal(Str.headline("order_line_item"), "Order Line Item");
    assert.equal(Str.squish("  hello   world  "), "hello world");
    assert.equal(Str.mask("andrew@logres.io", "*", 2, 4), "an****@logres.io");
    assert.equal(Str.between("a[hello]b", "[", "]"), "hello");
    assert.equal(Str.isMatch("api/*/posts", "api/v1/posts"), true);
    assert.equal(Str.isUuid(Str.uuid()), true);
    assert.equal(Str.isUuid(Str.uuidv7()), true);
    assert.equal(Str.isUlid(Str.ulid()), true);
    assert.equal(Str.isJson('{"ok":true}'), true);
    assert.equal(Str.random(24).length, 24);

    const ref = new Date("2026-12-14T12:00:00Z");
    const t = new Time(ref);
    assert.equal(t.startOfDay().toIso(), "2026-12-14T00:00:00.000Z");
    assert.equal(t.addHours(2).diffForHumans(ref), "in 2 hours");
    assert.equal(t.addDays(-3).diffForHumans(ref), "3 days ago");
    assert.equal(t.addMinutes(-5).isPast(ref), true);
    assert.equal(t.addMinutes(5).isFuture(ref), true);
    assert.equal(t.isToday(ref), true);
    assert.equal(new Time("2026-12-13T12:00:00Z").isWeekend(), true);
  });
});
