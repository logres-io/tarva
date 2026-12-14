---
title: Release Notes (main)
lead: Upcoming changes tracked on the Seroni main development branch ahead of the next tagged release.
---

## Planned on `main` (Next Release)

### Java 28 Readiness (March 2027)
- Migration of `@ValueBased` records (`Header`, `Cookie`, `WebhookSignature`, `ExportSignatureManifest`, etc.) to final JEP 401 Value Classes once finalized.

### TypeScript Multi-Worker Scaling
- Optional `HTTP_WORKERS` clustering (`reusePort: true` on Bun; `node:cluster` on Node.js) to saturate 4+ CPU containers alongside Seroni Java, Laravel Go, and Laravel Rust.

### Automated Subtree Mirrors
- Dedicated read-only mirrors (`seroni-java`, `seroni-ts`, `seroni-cli`) published via `.github/workflows/split.yml` (`splitsh-lite`) on every push to `main` and version tag.

:::note Stable Release
Looking for the stable 0.1 release notes? Switch the version selector in the sidebar to **0.1 (Latest)**.
:::
