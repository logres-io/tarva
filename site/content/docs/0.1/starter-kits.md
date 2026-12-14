---
title: Starter Kits
lead: Choose between zero-Node Datastar 1.0.5 hypermedia with the 118-component Seroni UI Kit, or Inertia v3 with React, Vue 3, or Svelte 5.
---

## Datastar 1.0.5 + Seroni UI Kit (Recommended for Speed)

Scaffold a server-rendered reactive application with zero frontend bundler, zero `node_modules`, and live Server-Sent Events morphing:

```sh
seroni new portal --datastar
```

Includes:
- 118 precompiled JTE components (`seroni-ui`) or XSS-safe `Kit` components (`@seroni/ui`)
- Bundled `kit.css`, `datastar.js` 1.0.5, and Lucide SVG icon sprite with immutable ETag caching
- Design tokens (`tokens.json`), light/dark `ClientTheme`, and `en`/`af` localization bundles
- Built-in operational dashboard mounted at `/_seroni`

## Inertia v3 Starters (React, Vue 3, Svelte 5)

If your team prefers a full SPA component model without building a separate REST/GraphQL API, scaffold an Inertia v3 starter with Tailwind CSS and optional authentication (`--auth`):

```sh
seroni new shop --frontend=react --auth
seroni new shop --vue --auth
seroni new shop --svelte --auth
```

All three starters include Vite+ HMR integration, shared auth/flash props, error bag handling, and full Inertia v3 `defer`, `merge`, `scroll`, and `live` prop support.

## TypeScript Starter (`--ts`)

```sh
seroni new api --ts --runtime=bun    # Bun.serve + bun:sqlite / Bun.SQL + Bun AOT
seroni new api --ts --runtime=node   # uWebSockets.js + node:sqlite / postgres.js
```
