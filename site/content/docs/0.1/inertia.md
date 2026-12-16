---
title: Inertia v3
lead: Build modern React, Vue 3, or Svelte 5 single-page applications without writing a separate API layer.
---

## Full Inertia v3 Protocol

Both Tarva Java and `@tarva/ui` implement the complete Inertia v3 server protocol:
- Initial HTML root shell with `data-page` JSON and `Vary: X-Inertia`
- `X-Inertia: true` JSON visits & `X-Inertia-Version` conflict reloads (`409` + `X-Inertia-Location`)
- Automatic `302` → `303` redirect conversion on `PUT` / `PATCH` / `DELETE`
- Partial reloads (`X-Inertia-Partial-Data`, `X-Inertia-Partial-Component`), `optional`, `defer` (grouped), `merge`, `always`, `scroll`, and `live` props

:::tabs
```java Java 27
return Inertia.render("Projects/Index", Map.of(
    "title", "Projects",
    "items", Inertia.merge(projects),
    "feed", Inertia.scroll(activityPage),
    "online", Inertia.live("workspace." + workspaceId, "presence.updated", () -> presence.count()),
    "stats", Inertia.defer(() -> analytics.summary(), "analytics"),
    "audit", Inertia.optional(() -> auditLog.recent())
));
```
```ts TypeScript
import { Inertia } from "@tarva/ui";

return Inertia.render(req, "Projects/Index", {
  title: "Projects",
  items: Inertia.merge(projects),
  feed: Inertia.scroll(activityPage, {
    pageName: "page",
    currentPage: page,
    previousPage: page > 1 ? page - 1 : null,
    nextPage: hasMore ? page + 1 : null,
  }),
  online: Inertia.live(`workspace.${workspaceId}`, "presence.updated", () => presence.count()),
  stats: Inertia.defer(() => analytics.summary(), "analytics"),
  audit: Inertia.optional(() => auditLog.recent()),
});
```
:::

## Shared Props Middleware

Attach `inertiaMiddleware` (TypeScript) or `InertiaMiddleware` (Java) to share auth state, flash notices, and validation errors across every page automatically.
