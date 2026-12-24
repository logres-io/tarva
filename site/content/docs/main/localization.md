---
title: Localization
lead: Multi-locale message catalogs, case-aware parameter substitution, Laravel pipe pluralization, fallback chains, request locale middleware, and UI kit i18n bundles for Java 27 and TypeScript.
---

## Configuring `Translator` & Message Catalogs

Both Tarva Java (`dev.tarva.lang.Translator` & `Lang`) and Tarva TypeScript (`@tarvajs/core`'s `Translator`) provide a Laravel-idiomatic localization engine with dot-flattened catalogs, `:param` interpolation, pipe pluralization, fallback locales, and scoped per-request locale overrides (`ScopedValue` in Java 27; `AsyncLocalStorage` in TypeScript).

In Java, `Translator::boot` reads `APP_LOCALE` (default `en`), `APP_FALLBACK_LOCALE` (default `en`), and `APP_LANG_PATH` (default `resources/lang`), automatically loading both flat `<locale>.json` files and grouped `<locale>/<group>.json` files (so `resources/lang/af/messages.json` keys resolve as `messages.<key>`).

:::tabs
```java Java 27
import dev.tarva.lang.Lang;
import dev.tarva.lang.Translator;

// Boot automatically from resources/lang/ in bootstrap/App:
var app = Application.configure(env)
    .withServices(Translator.KEY, Translator::boot)
    .build();

// Or register lines programmatically (flat or nested maps):
Translator translator = new Translator("en", "en")
    .loadDirectory(Path.of("resources/lang"))
    .addLines("en", Map.of(
        "messages", Map.of(
            "welcome", "Welcome, :name!",
            "greeting", "HELLO :NAME — :Name joined.",
            "apples", "{0} No apples|{1} One apple|[2,*] :count apples")))
    .addLines("af", Map.of(
        "messages", Map.of(
            "welcome", "Welkom, :name!",
            "apples", "{0} Geen appels|{1} Een appel|[2,*] :count appels")));

// Inside any request, job, or app.call(...), use the static Lang facade:
String msg = Lang.get("messages.welcome", Map.of("name", "alice")); // "Welcome, alice!"
boolean exists = Lang.has("messages.welcome");                      // true
```
```ts TypeScript
import { ServiceKey, Translator } from "@tarvajs/core";

export const TRANSLATOR = ServiceKey.create<Translator>("translator");

const translator = new Translator("en", "en")
  .addMessages("en", {
    messages: {
      welcome: "Welcome, :name!",
      greeting: "HELLO :NAME — :Name joined.",
      apples: "{0} No apples|{1} One apple|[2,*] :count apples",
    },
  })
  .addMessages("af", {
    messages: {
      welcome: "Welkom, :name!",
      apples: "{0} Geen appels|{1} Een appel|[2,*] :count appels",
    },
  });

const msg = translator.get("messages.welcome", { name: "alice" }); // "Welcome, alice!"
const exists = translator.has("messages.welcome");                   // true
```
:::

### JSON Catalog Structure (Java)

Place JSON translation files under `resources/lang/`:

```text
resources/lang/
├── en.json               # Top-level keys: Lang.get("Sign in")
├── af.json
├── en/
│   ├── messages.json     # Group keys: Lang.get("messages.welcome")
│   └── billing.json      # Group keys: Lang.get("billing.paid")
└── af/
    └── messages.json
```

Nested objects inside any JSON file are flattened with dot notation (`{"invoice": {"paid": "Paid"}}` → `"billing.invoice.paid"`).

## Parameter Replacement & Case Formatting

Both runtimes support case-sensitive placeholder capitalization matching Laravel's translator:

- `:name` substitutes the raw value (`"alice"`)
- `:Name` capitalizes the first character (`"Alice"`)
- `:NAME` uppercases the entire value (`"ALICE"`)

:::tabs
```java Java 27
Lang.get("messages.greeting", Map.of("name", "alice"));
// -> "HELLO ALICE — Alice joined."

// Override locale for a single lookup without changing the active scope:
Lang.get("messages.welcome", Map.of("name", "Pieter"), "af");
// -> "Welkom, Pieter!"
```
```ts TypeScript
translator.get("messages.greeting", { name: "alice" });
// -> "HELLO ALICE — Alice joined."

// Override locale for a single lookup:
translator.get("messages.welcome", { name: "Pieter" }, "af");
// -> "Welkom, Pieter!"
```
:::

## Pluralization (`choice`)

Use `Lang.choice(...)` / `translator.choice(...)` with pipe-separated (`|`) strings. Tarva supports both two-part singular/plural forms (`"item|items"`) and explicit exact (`{n}`) or bounded/unbounded range (`[min,max]`, `[2,*]`, `[*,0]`) rules. The `:count` placeholder is injected automatically alongside any custom replacements:

:::tabs
```java Java 27
Lang.addLines("en", Map.of(
    "tasks.simple", "1 task|:count tasks",
    "tasks.detailed", "{0} No open tasks|{1} 1 open task|[2,10] :count open tasks|[11,*] Many (:count) open tasks"));

Lang.choice("tasks.detailed", 0);  // "No open tasks"
Lang.choice("tasks.detailed", 1);  // "1 open task"
Lang.choice("tasks.detailed", 5);  // "5 open tasks"
Lang.choice("tasks.detailed", 25); // "Many (25) open tasks"

// With additional replacements and explicit locale:
Lang.choice("messages.apples", 3, Map.of(), "af"); // "3 appels"
```
```ts TypeScript
translator.addMessages("en", {
  tasks: {
    simple: "1 task|:count tasks",
    detailed: "{0} No open tasks|{1} 1 open task|[2,10] :count open tasks|[11,*] Many (:count) open tasks",
  },
});

translator.choice("tasks.detailed", 0);  // "No open tasks"
translator.choice("tasks.detailed", 1);  // "1 open task"
translator.choice("tasks.detailed", 5);  // "5 open tasks"
translator.choice("tasks.detailed", 25); // "Many (25) open tasks"

// With explicit locale:
translator.choice("messages.apples", 3, undefined, "af"); // "3 appels"
```
:::

## Fallback Locales

When a key is missing in the active locale:

- **Java 27:** Normalizes tags (`pt_BR` → `pt-br`), checks the exact locale (`pt-br`), then its base language (`pt`), then `fallbackLocale` (default `en`), and finally returns the key unchanged if no catalog defines it.
- **TypeScript:** Checks the active locale, then `fallbackLocale` (default `en`), and finally returns the key unchanged.

## Request Locale Middleware (`SetLocale`)

Attach `SetLocale` (Java) or `setLocale` (TypeScript) to negotiate the active locale per HTTP request without mutating shared global state:

- **Java (`dev.tarva.lang.SetLocale`):** Checks `?lang=` (configurable query param; persists the chosen locale into `Session` under `"locale"` when a session is active), then the stored session locale, then `Accept-Language` matched against `supported` locales (supporting base-language fallback like `af-ZA` → `af`), and binds `Translator.CURRENT_LOCALE` via `ScopedValue`.
- **TypeScript (`@tarvajs/core`'s `setLocale`):** Checks `?lang=` (configurable `queryParam`), then `Accept-Language` matched against `supported` locales, and runs the downstream handler inside `translator.withLocale(...)` (`AsyncLocalStorage`).

:::tabs
```java Java 27
import dev.tarva.lang.SetLocale;

var app = Application.configure(env)
    .withServices(Translator.KEY, Translator::boot)
    .withMiddleware(m -> m.webDefaults()
        .alias("locale", new SetLocale(List.of("en", "af", "fr")))
        .appendToGroup("web", "locale"))
    .build();
```
```ts TypeScript
import { Application, setLocale } from "@tarvajs/core";

Application.configure(env).withMiddleware((m) =>
  m.append(setLocale(translator, { supported: ["en", "af", "fr"], queryParam: "lang" })),
);
```
:::

## Runtime Locale Switching

Temporarily switch locales inside background jobs, email renders, or multi-tenant loops using `withLocale(...)`. Because it is backed by `ScopedValue` (Java) and `AsyncLocalStorage` (TypeScript), concurrent requests and virtual threads remain completely isolated:

:::tabs
```java Java 27
String invoiceSubject = Lang.withLocale(customer.locale(), () ->
    Lang.get("billing.invoice_ready", Map.of("number", invoice.number())));

// Outside the block, Lang.locale() automatically reverts to the outer locale.
```
```ts TypeScript
const invoiceSubject = translator.withLocale(customer.locale, () =>
  translator.get("billing.invoice_ready", { number: invoice.number }),
);

// Outside the callback, translator.getLocale() reverts automatically.
```
:::

## UI Kit Message Bundles (`tarva-ui` & `@tarvajs/ui`)

Both `tarva-ui` (Java) and `@tarvajs/ui` (TypeScript) ship built-in `en` and `af` UI kit message catalogs using `{placeholder}` syntax (and CLDR plural categories in Java) for pagination, dialogs, toolbars, and empty states.

:::tabs
```java Java 27
import dev.tarva.ui.UiAssets;
import dev.tarva.ui.UiViews;
import dev.tarva.ui.i18n.Bundle;
import dev.tarva.ui.i18n.LocaleResolver;
import dev.tarva.ui.i18n.Messages;

// Layer your application's classpath catalogs on top of the built-in kit bundle:
Bundle bundle = Bundle.kit()
    .with(Bundle.loadClasspath(App.class.getClassLoader(), "i18n", List.of("en", "af")));

LocaleResolver resolver = LocaleResolver.builder()
    .supported("en", "af")
    .user(req -> req.cookie("tarva_locale"))
    .build();

UiViews ui = UiViews.builder(UiAssets.bundled())
    .locales(resolver)
    .catalogs(bundle)
    .build();

// Inside a handler:
Messages msg = ui.messages(request);
String label = msg.t("kit.diagram.source_label", Map.of("label", "Architecture"));
```
```ts TypeScript
import { LocaleResolver, MessageBundle } from "@tarvajs/ui";

const bundle = new MessageBundle()
  .addLocale("en", { "app.welcome": "Welcome, {name}" })
  .addLocale("af", { "app.welcome": "Welkom, {name}" });

router.get("/", (req) => {
  const locale = LocaleResolver.resolve(req, ["en", "af"]); // ?lang=, tarva_locale cookie, Accept-Language
  const msg = bundle.forLocale(locale);
  const greeting = msg.t("app.welcome", { name: "Jane" });
  return TarvaResponse.text(greeting);
});
```
:::

## Testing Localization

Verify translations, fallbacks, and middleware negotiation directly in tests. In Java `tarva-ui`, attach `Bundle.onMissing((locale, key) -> ...)` to fail tests immediately whenever a template references an undefined key:

:::tabs
```java Java 27
@Test
void negotiatesLocaleFromQueryAndAcceptLanguage() {
    try (Application app = testApp()) {
        TestClient client = TestClient.of(app);

        client.withHeader("Accept-Language", "af-ZA,en;q=0.8")
            .get("/greeting")
            .assertOk()
            .assertSee("Welkom");

        client.get("/greeting?lang=en")
            .assertOk()
            .assertSee("Welcome");
    }
}

@Test
void failsIfUiCatalogKeyIsMissing() {
    Bundle strict = Bundle.kit().onMissing((loc, key) -> {
        throw new AssertionError("Missing i18n key [" + key + "] for locale " + loc);
    });
    assertThat(strict.messages("af").t("kit.list.next")).isNotBlank();
}
```
```ts TypeScript
import { expect, test } from "bun:test";

test("negotiates locale and falls back cleanly", async () => {
  const res = await client
    .withHeader("Accept-Language", "af-ZA,en;q=0.8")
    .get("/greeting");
  res.assertOk().assertSee("Welkom");

  expect(translator.get("messages.only_in_english", undefined, "af")).toBe("English fallback");
});
```
:::
