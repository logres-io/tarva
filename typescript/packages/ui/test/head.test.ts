import assert from "node:assert/strict";
import { describe, it } from "node:test";
import { Application, Env, TarvaResponse } from "@tarvajs/core";
import { TestClient } from "@tarvajs/testing";
import { Head, HeadConfig, HeadTag, SafeHtml, escapeJsonForScript } from "@tarvajs/ui";

describe("@tarvajs/ui — Head Builder, HeadConfig, HeadTag, XSS & JSON-LD escaping", () => {
  it("renders title, titleTemplate, description, canonical, Open Graph, Twitter, meta, link, and JSON-LD", () => {
    const head = Head.create()
      .title("Pricing")
      .titleTemplate("%s — Acme Cloud")
      .description("Simple plans for every team.")
      .robots("index, follow")
      .canonical("https://acme.example/pricing")
      .openGraph({
        type: "website",
        siteName: "Acme Cloud",
        image: "https://acme.example/og-pricing.png",
      })
      .twitter({
        card: "summary_large_image",
        site: "@acmecloud",
        creator: "@ada",
      })
      .meta("theme-color", "#0f766e")
      .property("article:author", "Ada Lovelace")
      .link("icon", "/favicon.svg", { type: "image/svg+xml" })
      .jsonLd({
        "@context": "https://schema.org",
        "@type": "WebPage",
        name: "Pricing",
      });

    const rendered = head.tags();
    assert.ok(rendered instanceof SafeHtml);
    const markup = rendered.value;

    assert.ok(markup.includes("<title>Pricing — Acme Cloud</title>"));
    assert.ok(markup.includes('<meta name="description" content="Simple plans for every team.">'));
    assert.ok(markup.includes('<meta name="robots" content="index, follow">'));
    assert.ok(markup.includes('<link rel="canonical" href="https://acme.example/pricing">'));
    assert.ok(markup.includes('<meta property="og:type" content="website">'));
    assert.ok(markup.includes('<meta property="og:site_name" content="Acme Cloud">'));
    assert.ok(markup.includes('<meta property="og:title" content="Pricing">'));
    assert.ok(markup.includes('<meta property="og:description" content="Simple plans for every team.">'));
    assert.ok(markup.includes('<meta property="og:url" content="https://acme.example/pricing">'));
    assert.ok(markup.includes('<meta property="og:image" content="https://acme.example/og-pricing.png">'));
    assert.ok(markup.includes('<meta name="twitter:card" content="summary_large_image">'));
    assert.ok(markup.includes('<meta name="twitter:site" content="@acmecloud">'));
    assert.ok(markup.includes('<meta name="twitter:creator" content="@ada">'));
    assert.ok(markup.includes('<meta name="theme-color" content="#0f766e">'));
    assert.ok(markup.includes('<meta property="article:author" content="Ada Lovelace">'));
    assert.ok(markup.includes('<link rel="icon" href="/favicon.svg" type="image/svg+xml">'));
    assert.ok(markup.includes('<script type="application/ld+json">'));
    assert.ok(markup.includes('"@type":"WebPage"'));

    // Keyed tags carry unique data-inertia attributes for SPA head replacement
    const keyed = head.keyedTags();
    assert.ok(keyed.some((t) => t.startsWith('<title data-inertia="title">Pricing — Acme Cloud</title>')));
    assert.ok(keyed.some((t) => t.includes('data-inertia="canonical"')));
    assert.ok(keyed.some((t) => t.includes('data-inertia="og:title"')));
    assert.ok(keyed.some((t) => t.includes('data-inertia="schema:')));
  });

  it("strictly escapes XSS payloads in every tag and neutralizes </script> in JSON-LD", () => {
    const xss = '</title><script>alert("xss")</script>';
    const attrXss = '" onmouseover="alert(1)" x="';
    const ldPayload = {
      "@context": "https://schema.org",
      "@type": "Article",
      headline: 'Breaking </script><script>alert("pwn")</script> & <!-- comment -->',
      lineSep: "a\u2028b\u2029c",
    };

    const markup = Head.create()
      .title(xss)
      .description(attrXss)
      .canonical(`https://evil.test/${attrXss}`)
      .meta("author", attrXss)
      .property("og:title", xss)
      .twitter("title", xss)
      .link("alternate", `https://evil.test/?q=${attrXss}`)
      .jsonLd(ldPayload)
      .tags().value;

    // No raw <script> or </script> inside attributes/title/JSON-LD
    assert.ok(!markup.includes('<script>alert("xss")</script>'));
    assert.ok(!markup.includes('alert("pwn")</script>'));
    assert.ok(!markup.includes('onmouseover="alert(1)"'));
    assert.ok(markup.includes("&lt;/title&gt;&lt;script&gt;alert(&quot;xss&quot;)&lt;/script&gt;"));

    // Extract JSON-LD block and verify neutralization + exact round-trip via JSON.parse
    const scriptMatch = /<script type="application\/ld\+json">([\s\S]*?)<\/script>/.exec(markup);
    assert.ok(scriptMatch?.[1], "expected JSON-LD script block");
    assert.ok(!scriptMatch[1].includes("</script>"));
    assert.ok(!scriptMatch[1].includes("<!--"));
    assert.ok(scriptMatch[1].includes("\\u003c/script\\u003e"));
    assert.deepEqual(JSON.parse(scriptMatch[1]), ldPayload);

    // Direct helper check
    const escapedJson = escapeJsonForScript({ html: "</script>&<!--" });
    assert.ok(!escapedJson.includes("<"));
    assert.ok(!escapedJson.includes(">"));
    assert.ok(!escapedJson.includes("&"));
    assert.deepEqual(JSON.parse(escapedJson), { html: "</script>&<!--" });

    // Invalid tag/attribute names are rejected
    assert.throws(() => new HeadTag("meta><script", { name: "x" }), /Invalid HTML head tag name/);
    assert.throws(() => new HeadTag("meta", { "x\" onclick": "1" }), /Invalid HTML attribute name/);
  });

  it("supports HeadConfig defaults, request-scoped Head.merge/setTitle, and canonicalCurrentUrl", async () => {
    const config = HeadConfig.of(
      Head.create()
        .titleTemplate("%s · Tarva App")
        .siteName("Tarva App")
        .canonicalCurrentUrl("page"),
      (status) => Head.create().title(`Error ${status}`).robots("noindex"),
    );

    assert.equal(config.forErrorStatus(404)?.titleValue, "Error 404");
    assert.equal(config.forErrorStatus(404)?.robotsValue, "noindex");

    const app = Application.configure(
      Env.of({ APP_ENV: "testing", APP_URL: "https://app.tarva.dev/" }),
    )
      .withServices(HeadConfig.KEY, () => config)
      .withRouting((r) => {
        r.get("/articles", () => {
          Head.setTitle("Articles");
          Head.merge(Head.create().description("Latest articles"));
          return TarvaResponse.html(Head.tags().value);
        });
        r.get("/no-canon", () => {
          Head.merge(Head.create().title("Private").noCanonical());
          return TarvaResponse.html(Head.render().value);
        });
      })
      .build();

    const client = TestClient.of(app);

    const res = await client.get("/articles?page=2&utm_source=ads");
    res
      .assertOk()
      .assertSee("<title>Articles · Tarva App</title>")
      .assertSee('<meta name="description" content="Latest articles">')
      .assertSee('<link rel="canonical" href="https://app.tarva.dev/articles?page=2">')
      .assertSee('<meta property="og:site_name" content="Tarva App">');
    assert.ok(!res.text().includes("utm_source"));

    const noCanon = await client.get("/no-canon");
    noCanon.assertOk().assertSee("<title>Private · Tarva App</title>");
    assert.ok(!noCanon.text().includes('rel="canonical"'));

    await app.close();
  });
});
