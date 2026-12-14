---
title: Localization
lead: Negotiate request locales and format translated strings with placeholder interpolation and clean fallbacks.
---

## Message Bundles & Locale Negotiation

Both `seroni-core` / `seroni-ui` (Java) and `@seroni/ui` (TypeScript) ship built-in `en` and `af` UI kit message bundles, `{placeholder}` interpolation, `en` fallback, and `Accept-Language` / cookie / query locale resolution:

:::tabs
```java Java 27
String locale = LocaleResolver.resolve(request, List.of("en", "af"));
Messages msg = bundle.forLocale(locale);
String label = msg.get("kit.diagram.source_label", Map.of("label", "Architecture"));
```
```ts TypeScript
const locale = LocaleResolver.resolve(req, ["en", "af"]);
const msg = bundle.forLocale(locale);
const label = msg.t("kit.diagram.source_label", { label: "Architecture" });
```
:::
