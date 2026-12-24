---
title: Feature Flags
lead: Roll out features incrementally per user, team, or environment with boolean and rich variant flags, persistent database or memory stores, scoped evaluation, and test fakes.
---

## Configuring Feature Storage

Both Java 27 (`FeatureManager` / `Feature`) and TypeScript (`FeatureManager` in `@tarvajs/async`) provide Laravel Pennant-style feature flags backed by either in-memory storage or `DatabaseFeatureStore` (SQL persistence across SQLite, PostgreSQL, and MySQL), plus scoped interactions via `forScope(...)` and `FeatureFake` for tests.

:::tabs
```java Java 27
import dev.tarva.database.Database;
import dev.tarva.database.DatabaseFeatureStore;
import dev.tarva.feature.FeatureManager;
import dev.tarva.foundation.Application;

// In-memory store (default via FeatureManager::boot):
Application memApp = Application.configure(env)
    .withServices(FeatureManager.KEY, FeatureManager::boot)
    .build();

// Persistent SQL store (creates "features" table if missing):
Application dbApp = Application.configure(env)
    .withServices(FeatureManager.KEY, ctx -> {
        DatabaseFeatureStore store = new DatabaseFeatureStore(ctx.service(Database.KEY))
            .ensureTable();
        return new FeatureManager(store);
    })
    .build();
```
```ts TypeScript
import { DatabaseFeatureStore, FeatureManager } from "@tarvajs/async";

// In-memory store (default):
const memoryFeatures = new FeatureManager();

// Persistent SQL store (creates "tarva_features" table if missing):
const store = new DatabaseFeatureStore(db);
await store.ensureTable();
const features = new FeatureManager({ store });
```
:::

## Defining Boolean & Rich Variant Flags

Define global flags, typed per-scope flags, or **rich / multi-variant flags** (returning strings, numbers, or objects for A/B experiments and tiered configuration in Java).

In Java, once a resolver runs for a given `(feature, scope)` pair, the resolved value is **cached in the active `FeatureStore`** so subsequent checks return the exact same variant consistently for that user or tenant until forgotten or purged.

:::tabs
```java Java 27
import dev.tarva.feature.Feature;

// 1. Global boolean flag
Feature.define("maintenance-banner", () -> appConfig.bool("app.banner", false));

// 2. Typed scoped boolean flag (returns false automatically for non-matching scope types)
Feature.defineFor("ai-copilot", User.class, user -> "pro".equals(user.plan()) || user.isInternal());

// 3. Rich / multi-variant flag (A/B test returning variant strings)
Feature.define("checkout-flow", scope -> {
    if (scope instanceof User user) {
        return Math.floorMod(user.id().hashCode(), 100) < 20 ? "one-page-v2" : "classic";
    }
    return "classic";
});
```
```ts TypeScript
interface User {
  readonly id: string;
  readonly plan: "free" | "pro";
}

const features = new FeatureManager()
  .define("maintenance-banner", () => process.env.SHOW_BANNER === "true")
  .define<User>("ai-copilot", (user) => user?.plan === "pro")
  .define<User>("beta-search", async (user) => {
    return Boolean(user && (await isInBetaGroup(user.id)));
  });
```
:::

## Evaluating Flags & Scopes

### Scope Key Resolution (Java)

When evaluating a flag for a scope object in Java, `FeatureManager.scopeKey(scope)` resolves a stable string key in this order:

1. `null` -> `"__global__"`
2. Implements `FeatureScope` -> `scope.featureScopeKey()` (for example `"team:42"`)
3. Implements `Authenticatable` -> `"user:" + auth.authIdentifier()`
4. `String` -> used directly as the scope key
5. Any other object -> `ClassSimpleName + ":" + scope.toString()`

### Checking & Branching

:::tabs
```java Java 27
import dev.tarva.feature.Feature;
import dev.tarva.feature.FeatureScope;
import dev.tarva.feature.ScopedFeatureInteraction;

public record Team(long id, String tier) implements FeatureScope {
    @Override public String featureScopeKey() { return "team:" + id; }
}

// Boolean checks (global or scoped)
if (Feature.active("maintenance-banner")) {
    showBanner();
}
if (Feature.active("ai-copilot", currentUser)) {
    renderCopilot();
}
if (Feature.inactive("legacy-billing", team)) {
    useNewBilling();
}

// Rich variant value retrieval
Object variant = Feature.value("checkout-flow", currentUser); // "one-page-v2" or "classic"

// Scoped fluent helper (avoids repeating the scope argument)
ScopedFeatureInteraction userFlags = Feature.forScope(currentUser);
boolean hasCopilot = userFlags.active("ai-copilot");
Object flow = userFlags.value("checkout-flow");
Map<String, Object> allResolved = userFlags.all();

// Branching helper
Response res = Feature.when(
    "checkout-flow",
    currentUser,
    () -> renderNewCheckout(),
    () -> renderClassicCheckout()
);
```
```ts TypeScript
// Global check
if (await features.active("maintenance-banner")) {
  showBanner();
}

// Scoped fluent helper (`forScope` avoids repeating the scope argument):
const userFlags = features.forScope(currentUser, `user:${currentUser.id}`);
if (await userFlags.active("ai-copilot")) {
  renderCopilot();
}
```
:::

In Java, `Feature.active(...)` treats `Boolean.TRUE`, non-empty strings other than `"false"`, and non-null objects as truthy, and `null`, `Boolean.FALSE`, `""`, or `"false"` as falsy.

## Runtime Activation, Deactivation & Cache Purging

Override any flag at runtime (for example from an admin panel, support tool, or rollout command) without redeploying:

:::tabs
```java Java 27
import dev.tarva.feature.Feature;

// Activate globally, for a specific scope, or with a specific variant value:
Feature.activate("maintenance-banner");
Feature.activate("ai-copilot", currentUser);
Feature.activate("checkout-flow", currentUser, "one-page-v2");

// Deactivate globally or for a specific scope:
Feature.deactivate("ai-copilot", currentUser);

// Forget cached resolution for one scope (forces resolver to re-run next time):
Feature.forget("ai-copilot", currentUser);

// Purge cached entries across ALL scopes for specific flags (or call purge() with no args to clear all):
Feature.purge("ai-copilot", "checkout-flow");
Feature.purge();
```
```ts TypeScript
// Global override ("*") or scoped override:
features.activate("maintenance-banner");
features.activate("ai-copilot", `user:${user.id}`);
features.deactivate("ai-copilot", `user:${user.id}`);
```
:::

In TypeScript, scoped overrides (`flag:<scopeKey>`) take precedence over global overrides (`flag:*`), which in turn take precedence over the flag's resolver function.

## Testing with `FeatureFake`

Isolate feature flag state per test so overrides never leak into sibling tests or touch a shared database table.

:::tabs
```java Java 27
import dev.tarva.feature.Feature;
import dev.tarva.feature.FeatureFake;

try (FeatureFake fake = FeatureFake.on(app)) {
    fake.activate("ai-copilot", testUser)
        .activate("checkout-flow", testUser, "one-page-v2")
        .deactivate("maintenance-banner");

    TestClient.of(app)
        .actingAs(testUser)
        .get("/dashboard")
        .assertStatus(200)
        .assertSee("AI Copilot");

    fake.assertActive("ai-copilot", testUser);
    fake.assertInactive("maintenance-banner");
}
```
```ts TypeScript
import { FeatureFake } from "@tarvajs/async";

const fake = new FeatureFake({ "ai-copilot": true, "legacy-ui": false });
fake.set("beta-search", true, "user:42");

expect(await fake.active("ai-copilot")).toBe(true);
expect(await fake.active("beta-search", undefined, "user:42")).toBe(true);

await fake.assertActive("ai-copilot");
await fake.assertInactive("legacy-ui");
fake.assertChecked("ai-copilot", 1);
fake.assertNotChecked("unused-flag");

fake.reset(); // clears check history
```
:::
