---
title: Configuration
lead: Manage environment variables, typed configuration values, and multi-environment profiles without YAML sprawl.
---

## Environment Files

Every Tarva application reads `.env` at startup alongside OS environment variables (OS variables always win in production). Never commit `.env` to source control — commit `.env.example` instead.

```sh
APP_NAME=BillingPortal
APP_ENV=local
APP_DEBUG=true
APP_KEY=base64:...
HTTP_HOST=127.0.0.1
HTTP_PORT=8000
HTTP_WORKERS=1
DATABASE_URL=sqlite:./storage/app.db
DB_MAX_CONNECTIONS=16
```

## Reading Typed Configuration

Access validated, strongly typed configuration through `Config` (bound on `BootContext` and `Application`). Missing required keys fail fast at boot with a clear `ConfigError`.

:::tabs
```java Java 27
Config config = ctx.config();
String host = config.string("HTTP_HOST", "127.0.0.1");
int port = config.integer("HTTP_PORT", 8000);
boolean debug = config.bool("APP_DEBUG", false);
String stripeKey = config.require("STRIPE_SECRET");
```
```ts TypeScript
const host = ctx.config.string("HTTP_HOST", "127.0.0.1");
const port = ctx.config.int("HTTP_PORT", 8000);
const debug = ctx.config.bool("APP_DEBUG", false);
const stripeKey = ctx.config.require("STRIPE_SECRET");
```
:::

## Key Environment Variables

| Variable | Default | Purpose |
|---|---|---|
| `APP_ENV` | `local` | Runtime environment (`local`, `testing`, `production`) |
| `APP_DEBUG` | `true` (non-prod) | Include stack traces in error responses |
| `APP_KEY` / `APP_PREVIOUS_KEYS` | — | 32-byte `base64:` AES-256-GCM encryption keys (rotation supported) |
| `HTTP_EVENT_LOOPS` | `2` (≥4 cores) | Vert.x Netty event loop count (Java) |
| `IO_TRANSPORT` | `nio` | Netty transport on Linux (`nio`, `epoll`, `io_uring`) |
| `HTTP_ENGINE` | `uws` | Node.js HTTP engine override (`uws` or `node`) |
| `HTTP_WORKERS` | `1` | TypeScript HTTP worker count (`1`, integer `N`, or `auto` using cgroup-aware cores) |
| `CPU_POOL_SIZE` | `auto` | Default worker thread count for `app.cpu()` / `CpuPool` (`auto` or integer `N`) |
| `DATABASE_URL` | `sqlite:...` | Primary SQL connection URI (`sqlite:`, `postgres://`, `mysql://`) |
| `DB_READ_URL` | — | Optional read-replica connection URI |
| `DB_MAX_CONNECTIONS` | `16` | Total connection pool budget (auto-split across `HTTP_WORKERS > 1`) |
| `TARVA_DB_POOL_SPLIT` | `true` | Set to `false` to disable automatic per-worker DB pool splitting |
