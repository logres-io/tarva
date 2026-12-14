---
title: Logging
lead: Zero-XML structured key-value logging configured via LOG_* environment variables with automatic Context enrichment.
---

## Structured Logging

Seroni Java replaces Logback XML with `seroni-logging` (zero-XML SLF4J 2 backend supporting `stderr`, `stdout`, `file`, `daily`, `stack`, and `null` channels in both `text` and `json` formats, native-image ready). Seroni TypeScript ships an identical zero-dependency `Logger` on `Application.logger`.

Every log entry automatically appends all visible `Context` fields (`request_id`, `trace_id`, `tenant_id`, etc.) while keeping `Context.addHidden(...)` keys out of log output.

:::tabs
```java Java 27
private static final Logger log = LoggerFactory.getLogger(BillingHandler.class);

log.atInfo()
    .addKeyValue("invoice_id", invoice.id())
    .addKeyValue("amount_cents", invoice.amountCents())
    .log("invoice charged");
```
```ts TypeScript
Current.app().logger.info("invoice charged", {
  invoice_id: invoice.id,
  amount_cents: invoice.amountCents,
});
```
:::

## Configuration

| Variable | Values | Default |
|---|---|---|
| `LOG_CHANNEL` | `stderr`, `stdout`, `file`, `daily`, `stack`, `null` | `stderr` |
| `LOG_FORMAT` | `text`, `json` | `text` |
| `LOG_LEVEL` | `debug`, `info`, `warn`, `error` | `info` |
| `LOG_REQUESTS` | `true`, `false` | `true` (off in `testing`) |
