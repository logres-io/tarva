---
title: Task Scheduling
lead: Define 5-field UTC cron schedules in code with distributed CacheLock overlap prevention.
---

## Defining Scheduled Tasks

Instead of maintaining fragile crontab entries per server, register schedules in code and invoke `seroni schedule:run` every minute (or `seroni schedule:work` as a daemon). `.withoutOverlapping()` acquires a `CacheLock` so a slow task never runs concurrently across replicas.

:::tabs
```java Java 27
schedule.task("sync-ledger", Ledger::sync)
    .everyFiveMinutes()
    .withoutOverlapping(Duration.ofMinutes(5));

schedule.task("nightly-cleanup", Cleanup::run)
    .dailyAt(2, 30);
```
```ts TypeScript
const scheduler = new Scheduler(cache);

scheduler.task("sync-ledger", () => Ledger.sync())
  .everyFiveMinutes()
  .withoutOverlapping(300);

scheduler.task("nightly-cleanup", () => Cleanup.run())
  .dailyAt(2, 30);

await scheduler.runDue();
```
:::
