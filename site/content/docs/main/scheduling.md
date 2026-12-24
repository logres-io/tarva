---
title: Task Scheduling
lead: Define version-controlled cron schedules in code with fluent cadences, timezone evaluation, distributed CacheLock overlap prevention, single-server execution, lifecycle hooks, and deterministic tests.
---

## Defining Scheduled Tasks

Instead of maintaining fragile crontab entries across servers, declare recurring work directly in application code. Tarva Java binds a `Schedule` service via `Schedule.KEY` (supporting callbacks, queued jobs, and shell commands), while Tarva TypeScript provides `Scheduler` in `@tarvajs/async`.

:::tabs
```java Java 27
import dev.tarva.foundation.Application;
import dev.tarva.schedule.Schedule;
import java.time.DayOfWeek;
import java.time.Duration;

Application app = Application.configure(env)
    .withServices(Schedule.KEY, Schedule.define(schedule -> {
        // 1. In-process callback
        schedule.call("sync-ledger", Ledger::sync)
            .everyFiveMinutes()
            .withoutOverlapping(Duration.ofMinutes(5))
            .onOneServer();

        // 2. Dispatch a queued job on a schedule
        schedule.job("nightly-digest", new SendDailyDigest())
            .dailyAt("08:00")
            .timezone("America/New_York");

        // 3. Execute an external command (throws if non-zero exit)
        schedule.exec("db-vacuum", List.of("pg_repack", "--all"))
            .weeklyOn(DayOfWeek.SUNDAY, 3, 0)
            .environments("production");
    }))
    .build();
```
```ts TypeScript
import { Scheduler } from "@tarvajs/async";

const scheduler = new Scheduler(cache);

// 1. In-process callback with overlap + single-server lock
scheduler
  .task("sync-ledger", async () => {
    await Ledger.sync();
  })
  .everyFiveMinutes()
  .withoutOverlapping(300)
  .onOneServer();

// 2. Dispatch a queued job on a schedule
scheduler
  .job(SendDailyDigest, {}, { name: "nightly-digest", queueManager: queue })
  .dailyAt(8, 0)
  .timezone("America/New_York");

// 3. Execute an external command
scheduler
  .exec("pg_repack", ["--all"], { name: "db-vacuum" })
  .weeklyOn(0, 3, 0)
  .environments("production");
```
:::

## Fluent Frequencies & 5-Field `CronExpression`

Both runtimes evaluate standard 5-field cron expressions (`minute hour day-of-month month day-of-week`, supporting `*`, lists `1,15`, ranges `1-5`, and steps `*/5`).

| Helper | Cron Expression | Java 27 | TypeScript |
| --- | --- | --- | --- |
| `.cron(expr)` | Custom 5-field expression | Yes | Yes |
| `.everyMinute()` | `* * * * *` | Yes | Yes |
| `.everyTwoMinutes()` / `Three` / `Four` | `*/2`, `*/3`, `*/4 * * * *` | Yes | Yes |
| `.everyFiveMinutes()` | `*/5 * * * *` | Yes | Yes |
| `.everyTenMinutes()` / `Fifteen` / `Thirty` | `*/10`, `*/15`, `0,30 * * * *` | Yes | Yes |
| `.hourly()` / `.hourlyAt(min)` | `0 * * * *` / `<min> * * * *` | Yes | Yes |
| `.everyTwoHours()` / `Three` / `Four` / `Six` | `0 */2..6 * * *` | Yes | Yes |
| `.daily()` / `.dailyAt(h, m)` / `.dailyAt("HH:mm")` | `0 0 * * *` / `<m> <h> * * *` | Yes | Yes |
| `.twiceDaily(h1, h2)` | `0 <h1>,<h2> * * *` | Yes | Yes |
| `.weekly()` / `.weeklyOn(dow, ...)` | `0 0 * * 0` / `<m> <h> * * <dow>` | Yes | Yes |
| `.monthly()` / `.monthlyOn(dom, ...)` | `0 0 1 * *` / `<m> <h> <dom> * *` | Yes | Yes |
| `.quarterly()` / `.yearly()` | `0 0 1 1-12/3 *` / `0 0 1 1 *` | Yes | Yes |

Both Java and TypeScript `ScheduledTask` also provide composable day-of-week modifiers (`.weekdays()`, `.weekends()`, `.mondays()`..`.sundays()`, `.days(...)`).

## Timezones, Environments & Filters

Both runtimes evaluate schedules in UTC by default (or `APP_TIMEZONE` in Java) and let individual tasks override their IANA timezone and gate execution with environment, time-window, and predicate filters:

:::tabs
```java Java 27
import java.time.LocalTime;

schedule.call("market-open-sync", Markets::sync)
    .everyFiveMinutes()
    .weekdays()
    .timezone("America/New_York")
    .between(LocalTime.of(9, 30), LocalTime.of(16, 0))
    .environments("production", "staging")
    .when(() -> Feature.active("live-market-sync"))
    .skip(() -> MaintenanceStore.KEY.get().isDown());

// Overnight windows work seamlessly with between / unlessBetween:
schedule.call("batch-reindex", Search::reindex)
    .hourly()
    .unlessBetween(LocalTime.of(8, 0), LocalTime.of(20, 0));
```
```ts TypeScript
scheduler
  .task("market-open-sync", () => Markets.sync())
  .everyFiveMinutes()
  .weekdays()
  .timezone("America/New_York")
  .between("09:30", "16:00")
  .environments("production", "staging")
  .when(() => features.active("live-market-sync"))
  .skip(() => maintenance.isDown());

// Overnight windows work seamlessly with between / unlessBetween:
scheduler
  .task("batch-reindex", () => Search.reindex())
  .hourly()
  .unlessBetween("08:00", "20:00");
```
:::

## Overlap Prevention & Multi-Server Coordination

Running a cron tick on multiple application servers requires preventing both slow-task pileups and duplicate execution across nodes:

- **`.withoutOverlapping(...)`**: Acquires a distributed `CacheLock` before running the task and releases it in a `finally` block. If a previous run is still holding the lock, the current tick is skipped.
- **`.onOneServer()`**: Claims a per-minute distributed `CacheLock` so only the first server in a cluster executes the task for that minute in both Java and TypeScript.
- **Use a shared cache**: locks live in the cache. The default cache store in Java, `memory`, only coordinates tasks inside one process, so with several servers set `CACHE_STORE` to `redis` or `database`. In TypeScript, pass a shared store to `new Scheduler(cache)`.
- **`.lockStore(name)` / `.runInBackground()` (Java)**: Pin locks to a named cache store, or let the tick report a long-running task as started instead of waiting for it.

In Java every due task already runs on its own virtual thread, so tasks in the same minute run side by side and one slow task never delays another. To lock the *whole* schedule to one instance rather than individual tasks, see [the in-process scheduler](#in-process-scheduler-java).

:::tabs
```java Java 27
schedule.call("reconcile-payouts", Payouts::reconcile)
    .everyTenMinutes()
    .withoutOverlapping(Duration.ofMinutes(30))
    .onOneServer()
    .lockStore("redis")
    .runInBackground();
```
```ts TypeScript
// Pass a shared DatabaseCacheStore or RedisCacheStore to coordinate locks across replicas:
const scheduler = new Scheduler(redisCache);

scheduler
  .task("reconcile-payouts", () => Payouts.reconcile())
  .everyTenMinutes()
  .withoutOverlapping(1800)
  .onOneServer();
```
:::

## Lifecycle Hooks

Attach `before`, `onSuccess`, `onFailure`, and `after` hooks in both Java and TypeScript to instrument tasks, report heartbeats, or alert on failures. `after` hooks always run in a `finally` block before releasing the overlap lock:

:::tabs
```java Java 27
schedule.call("billing-sync", Billing::sync)
    .hourly()
    .before(() -> metrics.increment("cron.started", "billing-sync"))
    .onSuccess(() -> Http.get(heartbeatUrl))
    .onFailure(err -> pagerDuty.alert("billing-sync failed", err))
    .after(() -> metrics.increment("cron.finished", "billing-sync"));
```
```ts TypeScript
scheduler
  .task("billing-sync", () => Billing.sync())
  .hourly()
  .before(() => metrics.increment("cron.started", "billing-sync"))
  .onSuccess(() => Http.get(heartbeatUrl))
  .onFailure((err) => pagerDuty.alert("billing-sync failed", err))
  .after(() => metrics.increment("cron.finished", "billing-sync"));
```
:::

## Running the Scheduler & CLI Commands

### Long Commands and Failing Tasks

In Java, `schedule.exec` stops a command after 60 seconds. Give longer ones their own limit:

```java Java 27
schedule.exec("db-vacuum", List.of("pg_repack", "--all"),
        process -> process.timeout(Duration.ofHours(2)))
    .weeklyOn(DayOfWeek.SUNDAY, 3, 0);
```

A task that fails does not stop the others that are due. In TypeScript, `scheduler.runDue()` throws its error after all have run, unless the task has an `onFailure` hook; `schedule:work` logs it and goes on. There, `withoutOverlapping()` without a cache works within one process; pass a shared cache store to cover several servers.

### CLI Commands (`schedule:run`, `schedule:work`, `schedule:list`)

Both Java (`tarva-console`) and TypeScript (`@tarvajs/console`) ship `schedule:run`, `schedule:work`, and `schedule:list`:

```bash
# Single cron entry executed every minute:
* * * * * cd /srv/app && tarva schedule:run >> /dev/null 2>&1

# Or run continuously in the foreground (evaluates once per minute boundary):
tarva schedule:work
tarva schedule:work --max-ticks=60

# Inspect all registered tasks, cron expressions, next due timestamp, and lock flags:
tarva schedule:list
```

`schedule:run` exits with code `0` when all due tasks succeed (or none are due) and `1` if any task fails.

In Java, `schedule:work --lock` (or `--lock-store=redis`) runs each minute on one instance only, so you can run the worker on every node; see below.

### In-Process Scheduler (Java)

You don't need a separate scheduler process, and a second JVM's memory, just to fire the schedule. `ScheduleWorker` runs the minute loop inside the application you already run, on its own virtual thread. Each minute's tick runs on a virtual thread too, and each due task on another, so the clock loop never waits for a task:

```java Java 27
import dev.tarva.schedule.ScheduleWorker;

var app = Application.configure(env)
    .withServices(Schedule.KEY, Schedule.define(Tasks::schedule))
    .withServer(VertxHttpServer.factory())
    .build();

app.serve();

// Every instance runs a worker; each minute runs on whichever claims it first.
var scheduler = ScheduleWorker.of(app)
    .lockAcrossInstances("redis")
    .start();
```

- **`lockAcrossInstances()` / `lockAcrossInstances(store)`**: At each minute the worker claims `schedule:tick:<minute>` in the cache. The instance that wins runs every task due that minute. The others report those tasks as `SKIPPED_OTHER_SERVER`. Use a store every instance shares (Redis or database): an in-memory store only coordinates workers inside one process. Omit the call when only one instance runs.
- **Failover without leases**: The claim is per minute, not a standing leader lock, so there is nothing to renew. If an instance dies, another simply claims the next minute. If the cache can't be reached, the minute is skipped (and logged) rather than run on every instance.
- **Spreading the load**: The lock decides *where the schedule fires*, not where the work happens. For heavy work, schedule a job (`schedule.job(...)`) so the task only dispatches it, and the queue workers on every instance share the work.
- **Shutdown**: `app.close()` stops a started worker and waits for ticks still running. `scheduler.close()` does the same on its own; `onTick(result -> ...)` observes each minute's `ScheduleRunResult`.

Per-task `.withoutOverlapping()` and `.onOneServer()` still apply inside a claimed minute; with the worker lock on, `.onOneServer()` is redundant but harmless.

### TypeScript Daemon & Multi-Worker Coordination

Call `scheduler.runDue()` from an external cron trigger, or start the in-process loop with `scheduler.start(...)`. When `HTTP_WORKERS > 1`, `scheduler.start()` automatically skips inside HTTP worker processes (`TARVA_HTTP_WORKER_ID >= 1`) so scheduled tasks run once rather than `N` times:

```ts TypeScript
const handle = scheduler.start({
  intervalMs: 60_000,
  onError: (err) => console.error("Scheduler tick failed:", err),
});

// On shutdown (waits for any in-flight tick to finish):
await handle.close();
```

## Testing Scheduled Tasks

Evaluate schedules deterministically by passing an explicit `Instant` / `Date` or advancing the application's fake clock — no waiting for real minutes to pass.

:::tabs
```java Java 27
import dev.tarva.schedule.Schedule;
import dev.tarva.schedule.ScheduleRunResult;
import dev.tarva.schedule.ScheduleTaskStatus;
import java.time.Instant;

app.run(() -> {
    Schedule schedule = Schedule.KEY.get();

    // Evaluate at an exact timestamp (Monday 2026-01-05 08:00 UTC):
    ScheduleRunResult res = schedule.runDue(Instant.parse("2026-01-05T08:00:00Z"));

    assertThat(res.hasFailures()).isFalse();
    assertThat(res.ranCount()).isGreaterThanOrEqualTo(1);
    assertThat(res.outcomes())
        .anyMatch(o -> o.name().equals("sync-ledger") && o.status() == ScheduleTaskStatus.RAN);
});
```
```ts TypeScript
import { MemoryCacheStore, Scheduler } from "@tarvajs/async";

const ran: string[] = [];
const scheduler = new Scheduler(new MemoryCacheStore());
scheduler.task("sync-ledger", () => { ran.push("sync-ledger"); }).everyFiveMinutes();
scheduler.task("nightly", () => { ran.push("nightly"); }).dailyAt(2, 30);

const executed = await scheduler.runDue(new Date("2026-01-05T02:30:00Z"));
expect(executed).toEqual(["sync-ledger", "nightly"]);
```
:::
