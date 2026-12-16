---
title: Feature Flags
lead: Roll out features incrementally per tenant, user, or environment with deterministic overrides.
---

## Defining & Evaluating Flags

:::tabs
```java Java 27
Feature.defineFor("ai-copilot", User.class, u -> u.plan().equals("pro"));

if (Feature.active("ai-copilot", currentUser)) {
    // render copilot UI
}
```
```ts TypeScript
const features = new FeatureManager()
  .define<{ plan: string }>("ai-copilot", (u) => u.plan === "pro");

if (await features.active("ai-copilot", currentUser, currentUser.id)) {
  // render copilot UI
}
```
:::
