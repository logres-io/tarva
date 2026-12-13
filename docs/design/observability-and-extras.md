# Observability, Utilities & Extras Design Contract

## 1. Context & Logging Channels
- `io.belac.larajava.context.Context` stores per-request or per-scope visible and hidden key-value pairs using `ScopedValue` (anchored lazily to `RequestScope` attributes inside HTTP requests so requests that never touch `Context` allocate zero bytes).
- `larajava-logging` supports `stderr`, `stdout`, `file`/`single`, `daily` (UTC date suffix + retention pruning via `LOG_DAYS`), `stack` (`LOG_STACK`), and `null`. `LogWriter` appends `Context.all()` automatically to every text and JSON log line while omitting hidden entries.
- `QueueManager` / `QueueWorker` propagate visible and hidden `Context` across async queues via `JobEnvelope` (zero overhead when context is empty).

## 2. Hashing (Argon2id + Bcrypt)
- Pure-Java RFC 7693 BLAKE2b + RFC 9106 Argon2id (`$argon2id$v=19$m=...,t=...,p=...$salt$tag`) in `io.belac.larajava.hash`.
- `Hasher` supports `HASH_DRIVER=bcrypt|argon2id` (`ARGON2_MEMORY`, `ARGON2_TIME`, `ARGON2_THREADS`), auto-detects the stored hash format in `check(...)`, and flags algorithm or cost drift via `needsRehash(...)`.

## 3. Queue Chains & Batches
- `Queue.chain(...)` executes registered jobs sequentially via internal `larajava.chain` payload, halting and firing `onFailure` on permanent step failure.
- `Queue.batch(...)` tracks total/pending/failed counts in `BatchRepository` (default `MemoryBatchRepository`), fires `progress`, `then`, `onFailure`, and `finallyDo` callbacks safely once under concurrent virtual-thread workers, and supports cancellation and dynamic `addToBatch`.

## 4. Feature Flags (`io.belac.larajava.feature`)
- Laravel Pennant parity: `Feature.define`, `active`, `inactive`, `value`, `activate`, `deactivate`, `forget`, `purge`, `forScope`, `when`, and `FeatureFake`.
- `MemoryFeatureStore` in `larajava-core` and `DatabaseFeatureStore` in `larajava-database`.

## 5. OAuth / Social Login (`io.belac.larajava.oauth`)
- Laravel Socialite parity: `OAuth.driver("github"|"google"|custom)` with cryptographic `state` + PKCE S256 stored in `Session`, token exchange and profile retrieval over Larajava's `Http` client, and `OAuthFake`.

## 6. OpenTelemetry Tracing (`io.belac.larajava.telemetry`)
- Zero-dependency W3C `traceparent` parser/injector, `ScopedValue`-backed `TraceContext`, `Span`, `Tracer`, `TracingMiddleware`, automatic outbound `traceparent` injection in `Http`, and `OtlpHttpSpanExporter` (OTLP/HTTP v1 JSON) + `MemorySpanExporter` + `LogSpanExporter`.
