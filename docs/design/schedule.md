# Design: Task Scheduler (phase 7b)

Reference: Laravel Go (`go.laravel.com/schedule`), Laravel Rust (`laravel::schedule`), and
Laravel PHP (`Illuminate\Console\Scheduling`).

All house rules apply: Java 27 no preview; one top-level type per file, no nested/inner/local/anonymous
classes; `@NullMarked`; `@ValueBased` records; `ScopedValue`; injected `InstantSource`; virtual
threads (`Threads.io()`); SLF4J structured key-value logging; no `ThreadLocal`; no mocks.

## Core (`larajava-core`, package `io.belac.larajava.schedule`)

### 1. Cron Expressions (`CronExpression`)

- Zero-dependency 5-field cron parser and zero-allocation matcher:
  `<minute> <hour> <day-of-month> <month> <day-of-week>`.
- Supports `*`, `*/n`, `a`, `a-b`, `a-b/n`, `a/n`, comma lists, month names (`JAN`–`DEC`),
  day-of-week names (`SUN`–`SAT`), Sunday as `0` or `7`, and standard macros (`@yearly`, `@annually`,
  `@monthly`, `@weekly`, `@daily`, `@midnight`, `@hourly`).
- Standard cron DOM/DOW semantics: when both DOM and DOW are restricted (neither `*`), matches if
  either matches; otherwise both must match.
- Precomputed bitmasks (`long minuteMask`, `int hourMask`, `int dayOfMonthMask`, `int monthMask`,
  `int dayOfWeekMask`) so `isDue(ZonedDateTime)` allocates nothing.
- `nextRunAfter(ZonedDateTime)` computes the next matching timestamp (for `schedule:list` and tests).
- Invalid expressions throw `InvalidCronExpressionException` (unchecked) immediately at parse time.

### 2. Scheduled Tasks (`ScheduledTask`)

Created via `Schedule`:
- `schedule.call(String name, ThrowingRunnable action)`
- `schedule.job(Object payload)` / `schedule.job(String name, Object payload)`
- `schedule.exec(String... command)` / `schedule.exec(String name, String... command)`

Fluent cadence helpers:
- `cron(String)`, `everyMinute()`, `everyTwoMinutes()`, `everyThreeMinutes()`, `everyFourMinutes()`,
  `everyFiveMinutes()`, `everyTenMinutes()`, `everyFifteenMinutes()`, `everyThirtyMinutes()`,
  `hourly()`, `hourlyAt(int)`, `everyTwoHours()`, `everyThreeHours()`, `everyFourHours()`,
  `everySixHours()`, `daily()`, `dailyAt(int, int)`, `dailyAt(String)`, `twiceDaily(int, int)`,
  `weekly()`, `weeklyOn(DayOfWeek, int, int)`, `monthly()`, `monthlyOn(int, int, int)`,
  `quarterly()`, `yearly()`.
- Day-of-week modifiers: `weekdays()`, `weekends()`, `sundays()`..`saturdays()`, `days(DayOfWeek...)`.

Filtering, timezone, overlap prevention, and hooks:
- `timezone(ZoneId)` (default from `APP_TIMEZONE` or `UTC`)
- `environments(String...)`
- `when(BooleanSupplier)` / `skip(BooleanSupplier)`
- `between(LocalTime, LocalTime)` / `unlessBetween(LocalTime, LocalTime)`
- **`withoutOverlapping()`** (default TTL 24h) / **`withoutOverlapping(Duration expiresAfter)`**:
  acquires a `CacheLock` keyed by `"larajava:schedule:overlap:" + mutexKey()` before running; skips
  with `ScheduleTaskStatus.SKIPPED_OVERLAP` if busy; always releases the lock on completion or error.
- **`onOneServer()`**: acquires a per-minute `CacheLock` keyed by
  `"larajava:schedule:one-server:" + mutexKey() + ":" + epochMinute` with TTL 2 minutes and leaves it
  to expire naturally so only one node runs that minute's occurrence (`SKIPPED_OTHER_SERVER` on peers).
- `lockStore(String storeName)` — selects a specific `CacheManager` store for locks (default store if unset).
- `runInBackground()` — runs the task on a virtual thread via `Application.background(...)`, releasing
  any overlap lock when the background task completes.
- `before(Runnable)`, `after(Runnable)`, `onSuccess(Runnable)`, `onFailure(Consumer<Throwable>)`.
- `description(String)` / `name(String)`.

### 3. Schedule Service & Execution Results

- **`Schedule`** (`ServiceKey<Schedule> KEY`, auto-booted empty in `ApplicationBuilder`):
  - `Schedule.define(Consumer<Schedule>)` -> `Function<BootContext, Schedule>`
  - `List<ScheduledTask> tasks()`
  - `List<ScheduledTask> dueTasks(Instant now, String environment)`
  - `ScheduleRunResult runDue()` / `ScheduleRunResult runDue(Instant now)`
- **`ScheduleTaskStatus`** enum: `RAN`, `RUNNING_IN_BACKGROUND`, `SKIPPED_NOT_DUE`,
  `SKIPPED_FILTER`, `SKIPPED_OVERLAP`, `SKIPPED_OTHER_SERVER`, `FAILED`.
- **`ScheduleTaskOutcome`** (`@ValueBased` record): `String name`, `String expression`,
  `ScheduleTaskStatus status`, `Duration duration`, `@Nullable Throwable error`.
- **`ScheduleRunResult`** (`@ValueBased` record): `Instant evaluatedAt`,
  `List<ScheduleTaskOutcome> outcomes`, with helpers `ranCount()`, `failedCount()`, `hasFailures()`,
  `outcome(String name)`.
- A failing task logs a structured error, runs `onFailure` and `after`, records `FAILED`, and never
  prevents other due tasks from running.

## Console Commands (`larajava-console`, package `io.belac.larajava.console`)

Registered automatically on `Console`:
- **`schedule:run`**: executes `Schedule.KEY.get().runDue()`, prints Laravel-style status lines
  (or `No scheduled commands are ready to run.`), exits `0` on success or `1` if any task failed.
- **`schedule:list`**: prints table of registered scheduled tasks (`CRON`, `NAME`, `NEXT DUE`, `OPTIONS`).
- **`schedule:work`**: runs `schedule:run` every minute on the minute until interrupted.
- **`queue:work`**: runs `QueueWorker` with `--connection`, `--queue`, `--sleep`, `--retry-after`,
  `--concurrency`, `--max-jobs`, `--max-time`, `--stop-when-empty`, `--once`.
- **`queue:failed`**, **`queue:retry`**, **`queue:flush`**: inspect, retry, and flush failed jobs.
