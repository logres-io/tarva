---
title: Views & Datastar UI Kit
lead: Build zero-Node reactive hypermedia applications using Datastar 1.0.5 SSE and the bundled Seroni UI Kit.
---

## Bundled UI Kit & Assets

Seroni ships an accessible, design-token-driven UI kit (`seroni-ui` with 118 precompiled JTE components in Java; `@seroni/ui` with XSS-safe `html` tagged templates and `Kit` components in TypeScript) alongside `kit.css`, `datastar.js` 1.0.5, `lucide-sprite.svg`, `tokens.json`, and `en`/`af` message bundles — all served with SHA-256 ETags and `Cache-Control: public, max-age=31536000, immutable`.

:::tabs
```java Java 27
UiAssets.mount(router);
router.get("/", req -> views.render(req, "pages/home", Map.of("title", "Dashboard")));

router.get("/live/metrics", req -> Datastar.stream(req, sse -> {
    sse.patchElements("<div id=\"counter\">42</div>");
    sse.patchSignals(Map.of("online", true));
}));
```
```ts TypeScript
UiAssets.mount(router);

router.get("/", () =>
  Kit.page({
    title: "Dashboard",
    body: Kit.card({
      title: "Live Counter",
      body: html`<div id="counter">0</div>
        ${Kit.button({ label: "Refresh", datastarOnClick: "@get('/live/metrics')" })}`,
    }),
  }),
);

router.get("/live/metrics", (req) =>
  Datastar.stream(req, async (sse) => {
    await sse.patchElements('<div id="counter">42</div>');
    await sse.patchSignals({ online: true });
  }),
);
```
:::

## Theme Tokens & CSP

`ThemeValues` validates every light/dark CSS custom property override against `tokens.json` and rejects CSS injection characters (`;`, `{`, `}`). `ViewCsp` attaches Datastar-safe Content-Security-Policy headers automatically.
