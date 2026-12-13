# Logging

`larajava-logging` is Larajava's own SLF4J backend. An application has no logging configuration
file: the `LOG_*` variables say everything, as they do in Laravel.

## Why not Logback

Libraries log through the SLF4J 2 API, and that does not change. What changed is the backend
an application ships with. Logback was the wrong choice for Larajava for four reasons:

- **XML.** Its ordinary configuration is `logback.xml`. Laravel configures logging with
  environment variables; an XML file in every application is foreign to it.
- **Start-up.** Reading that file cost 80–90 ms of a 440 ms cold start, more than any other
  single step (see [performance.md](../performance.md)). The XML is parsed and its appenders
  and encoders are created by reflection, which the code-generation rule excludes everywhere
  else.
- **Native image.** Those reflective classes each needed an entry in the native image's
  reachability metadata (fifteen in the benchmark app), and Logback had to be initialised at
  build time.
- **Size.** Two jars, about 900 KB, to write lines to standard error.

The alternatives were Logback with a programmatic `Configurator` (no XML, but the same jars,
start-up classes and metadata), `slf4j-simple` (configured by system properties, no JSON, and
it drops the key-value pairs that Larajava's logging rule depends on), and the JDK's
`System.Logger` (no structured pairs). A backend of about 500 lines that does what Larajava
needs is smaller than the configuration any of them would take.

An application that wants Logback, Log4j or anything else swaps the dependency: nothing in the
framework refers to `larajava-logging`.

## Settings

| Setting | Variable | Default |
|---|---|---|
| lowest level written | `LOG_LEVEL` | `info` |
| where lines go | `LOG_CHANNEL`: `stderr`, `stdout` or `null` | `stderr` |
| line format | `LOG_FORMAT`: `text` or `json` | `text` |
| levels by logger-name prefix | `LOG_LEVELS`, e.g. `app.jobs=debug,com.zaxxer=warn` | `io.netty=warn,io.vertx=warn` |

- Laravel's level names work: `notice` is `info`, `warning` is `warn`, and `critical`,
  `alert` and `emergency` are `error`. `off` writes nothing.
- A prefix matches whole name segments: `app` covers `app.Jobs` but not `application.Other`.
  The longest matching prefix wins.
- Netty and Vert.x stay at `warn` whatever `LOG_LEVEL` says, because their `debug` output is
  thousands of lines about their own start-up. Name them in `LOG_LEVELS` to hear them.
- A value that is not understood falls back to its default. A logger that fails on a spelling
  mistake would take the application down with it.
- The variables are read from the process environment and from `.env` in the working
  directory, as the application's own are, when the first logger is asked for.

## Output

Text, one line per event, then the stack trace if there is one:

```
2026-12-12T19:23:45.123Z INFO  app.Jobs - retrying job=42 reason="timed out"
```

JSON, one object per line, for a log collector:

```
{"time":"2026-12-12T19:23:45.123Z","level":"WARN","logger":"app.Jobs","message":"retrying","job":42,"queue":"high"}
```

Key-value pairs from `addKeyValue` are written as fields. Numbers and booleans stay numbers
and booleans in JSON; an exception adds `error` and `trace`.

## How it runs

- **Synchronous.** The calling thread formats the line and writes it. An asynchronous
  appender would need a platform thread of its own, against the threads rule.
- **A lock, not `synchronized`,** keeps lines whole, so a virtual thread that waits for it
  parks instead of pinning its carrier.
- **A level check is one integer comparison.** Nothing is formatted or allocated for an event
  below the level.
- **No reflection, no class-path scanning, no XML.** SLF4J finds the backend through
  `META-INF/services`, the standard `ServiceLoader` file.
- **Time comes from an `InstantSource`,** the system one unless `Logging.configure` is given
  another.

`Logging.configure(settings)` replaces the settings while the application runs, and loggers
already handed out follow. `Logging.configure(settings, stream, clock)` also sends the output
to another stream; tests use it to read what was written.

## Not done

- **Laravel's file channels** (`single`, `daily`) and `stack`. Twelve-factor applications log
  to standard error and let the platform collect it; a `daily` channel needs rotation and a
  retention rule, and is a later piece of work.
- **Request context.** Laravel's `Log::withContext` and `Context` facade add fields to every
  line of a request. The Java equivalent is a `ScopedValue` the writer reads; the SLF4J MDC is
  a `ThreadLocal`, which Larajava does not use, so MDC values are accepted and not written.
- **Markers** are accepted and not written.
