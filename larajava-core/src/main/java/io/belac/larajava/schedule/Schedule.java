package io.belac.larajava.schedule;

import io.belac.larajava.cache.CacheLock;
import io.belac.larajava.cache.CacheManager;
import io.belac.larajava.cache.CacheRepository;
import io.belac.larajava.foundation.Application;
import io.belac.larajava.foundation.BootContext;
import io.belac.larajava.foundation.Current;
import io.belac.larajava.foundation.ServiceKey;
import io.belac.larajava.process.Processes;
import io.belac.larajava.queue.Queue;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/// Application task scheduler bound via [Schedule#KEY]. Registers cron-scheduled callbacks, queued
/// jobs, and external commands, evaluates due tasks against the injected [InstantSource], and
/// coordinates overlap prevention and single-server locks via [CacheLock].
public final class Schedule {

  public static final ServiceKey<Schedule> KEY = ServiceKey.create("schedule");

  private static final Logger LOG = LoggerFactory.getLogger(Schedule.class);
  private static final Duration ONE_SERVER_LOCK_TTL = Duration.ofMinutes(2);

  private final InstantSource clock;
  private final ZoneId defaultTimezone;
  private final String environment;
  private final List<ScheduledTask> tasks = new ArrayList<>();
  private final CopyOnWriteArrayList<CompletableFuture<Void>> backgroundTasks =
      new CopyOnWriteArrayList<>();

  public Schedule(InstantSource clock, ZoneId defaultTimezone, String environment) {
    this.clock = clock;
    this.defaultTimezone = defaultTimezone;
    this.environment = environment;
  }

  /// Boots an empty [Schedule] using `APP_TIMEZONE` (default `UTC`).
  public static Schedule boot(BootContext ctx) {
    String tz = ctx.config().string("app.timezone", "UTC");
    ZoneId zone = tz.isBlank() ? ZoneOffset.UTC : ZoneId.of(tz);
    return new Schedule(ctx.clock(), zone, ctx.config().environment());
  }

  /// Returns a [BootContext] factory that defines scheduled tasks via `configure`.
  public static Function<BootContext, Schedule> define(Consumer<Schedule> configure) {
    return ctx -> {
      Schedule schedule = boot(ctx);
      configure.accept(schedule);
      return schedule;
    };
  }

  /// Schedules a callback task.
  public ScheduledTask call(String name, ThrowingRunnable action) {
    ScheduledTask task = new ScheduledTask(name, action, defaultTimezone);
    tasks.add(task);
    return task;
  }

  /// Schedules dispatching a queued job payload via [Queue#dispatch(Object)].
  public ScheduledTask job(Object payload) {
    return job(payload.getClass().getSimpleName(), payload);
  }

  /// Schedules dispatching a queued job payload under an explicit task `name`.
  public ScheduledTask job(String name, Object payload) {
    return call(name, () -> Queue.dispatch(payload));
  }

  /// Schedules an external process via [Processes#ensureSuccessful()].
  public ScheduledTask exec(String... command) {
    if (command.length == 0) {
      throw new IllegalArgumentException("command must not be empty");
    }
    return exec(String.join(" ", command), List.of(command));
  }

  /// Schedules an external process under an explicit task `name`.
  public ScheduledTask exec(String name, List<String> command) {
    List<String> cmd = List.copyOf(command);
    if (cmd.isEmpty()) {
      throw new IllegalArgumentException("command must not be empty");
    }
    return call(name, () -> Processes.ensureSuccessful().run(cmd));
  }

  public List<ScheduledTask> tasks() {
    return List.copyOf(tasks);
  }

  public ZoneId defaultTimezone() {
    return defaultTimezone;
  }

  /// Returns all tasks whose cron expression is due at `now` and whose filters pass.
  public List<ScheduledTask> dueTasks(Instant now) {
    List<ScheduledTask> due = new ArrayList<>();
    for (ScheduledTask task : tasks) {
      if (task.isDue(now) && task.passesFilters(now, environment)) {
        due.add(task);
      }
    }
    return List.copyOf(due);
  }

  /// Evaluates and executes all tasks due at `clock.instant()`.
  public ScheduleRunResult runDue() {
    return runDue(clock.instant());
  }

  /// Evaluates and executes all tasks due at `now`.
  public ScheduleRunResult runDue(Instant now) {
    List<ScheduleTaskOutcome> outcomes = new ArrayList<>(tasks.size());
    for (ScheduledTask task : tasks) {
      outcomes.add(evaluateAndRun(task, now));
    }
    return new ScheduleRunResult(now, outcomes);
  }

  /// Waits for any currently running `runInBackground()` scheduled tasks to finish.
  public void awaitBackground(Duration timeout) throws Exception {
    CompletableFuture<?>[] active = backgroundTasks.toArray(new CompletableFuture<?>[0]);
    if (active.length > 0) {
      CompletableFuture.allOf(active).get(timeout.toMillis(), TimeUnit.MILLISECONDS);
    }
  }

  private ScheduleTaskOutcome evaluateAndRun(ScheduledTask task, Instant now) {
    if (!task.isDue(now)) {
      return new ScheduleTaskOutcome(
          task.name(), task.expression(), ScheduleTaskStatus.SKIPPED_NOT_DUE, Duration.ZERO, null);
    }
    if (!task.passesFilters(now, environment)) {
      return new ScheduleTaskOutcome(
          task.name(), task.expression(), ScheduleTaskStatus.SKIPPED_FILTER, Duration.ZERO, null);
    }

    CacheLock overlapLock = null;
    if (task.isWithoutOverlapping()) {
      CacheRepository cache = resolveCache(task);
      String key = "schedule:overlap:" + task.mutexKey();
      overlapLock = cache.lock(key, task.overlapExpiresAfter());
      if (!overlapLock.acquire()) {
        LOG.atInfo()
            .setMessage("scheduled task skipped due to overlap")
            .addKeyValue("task", task.name())
            .addKeyValue("expression", task.expression())
            .log();
        return new ScheduleTaskOutcome(
            task.name(), task.expression(), ScheduleTaskStatus.SKIPPED_OVERLAP, Duration.ZERO, null);
      }
    }

    if (task.isOnOneServer()) {
      CacheRepository cache = resolveCache(task);
      long epochMinute = now.getEpochSecond() / 60L;
      String key = "schedule:one-server:" + task.mutexKey() + ":" + epochMinute;
      CacheLock serverLock = cache.lock(key, ONE_SERVER_LOCK_TTL);
      if (!serverLock.acquire()) {
        if (overlapLock != null) {
          overlapLock.release();
        }
        LOG.atInfo()
            .setMessage("scheduled task skipped because another server claimed this minute")
            .addKeyValue("task", task.name())
            .addKeyValue("expression", task.expression())
            .log();
        return new ScheduleTaskOutcome(
            task.name(),
            task.expression(),
            ScheduleTaskStatus.SKIPPED_OTHER_SERVER,
            Duration.ZERO,
            null);
      }
    }

    if (task.isRunInBackground()) {
      CacheLock lockToRelease = overlapLock;
      CompletableFuture<Void> future = new CompletableFuture<>();
      backgroundTasks.add(future);
      Runnable bg = () -> {
        try {
          executeWithHooks(task, lockToRelease);
        } finally {
          future.complete(null);
          backgroundTasks.remove(future);
        }
      };
      if (Current.hasApp()) {
        Application app = Current.app();
        app.background(bg);
      } else {
        Thread.startVirtualThread(bg);
      }
      return new ScheduleTaskOutcome(
          task.name(),
          task.expression(),
          ScheduleTaskStatus.RUNNING_IN_BACKGROUND,
          Duration.ZERO,
          null);
    }

    long started = System.nanoTime();
    Throwable error = executeWithHooks(task, overlapLock);
    Duration elapsed = Duration.ofNanos(System.nanoTime() - started);
    if (error != null) {
      return new ScheduleTaskOutcome(
          task.name(), task.expression(), ScheduleTaskStatus.FAILED, elapsed, error);
    }
    return new ScheduleTaskOutcome(
        task.name(), task.expression(), ScheduleTaskStatus.RAN, elapsed, null);
  }

  private @Nullable Throwable executeWithHooks(ScheduledTask task, @Nullable CacheLock overlapLock) {
    Throwable failure = null;
    try {
      for (Runnable before : task.beforeHooks()) {
        before.run();
      }
      task.action().run();
      for (Runnable onSuccess : task.onSuccessHooks()) {
        onSuccess.run();
      }
    } catch (Exception e) {
      failure = e;
      LOG.atError()
          .setMessage("scheduled task failed")
          .addKeyValue("task", task.name())
          .addKeyValue("expression", task.expression())
          .setCause(e)
          .log();
      for (Consumer<Throwable> onFailure : task.onFailureHooks()) {
        try {
          onFailure.accept(e);
        } catch (RuntimeException hookErr) {
          LOG.atError()
              .setMessage("scheduled task onFailure hook threw")
              .addKeyValue("task", task.name())
              .setCause(hookErr)
              .log();
        }
      }
    } finally {
      try {
        for (Runnable after : task.afterHooks()) {
          try {
            after.run();
          } catch (RuntimeException hookErr) {
            LOG.atError()
                .setMessage("scheduled task after hook threw")
                .addKeyValue("task", task.name())
                .setCause(hookErr)
                .log();
          }
        }
      } finally {
        if (overlapLock != null) {
          overlapLock.release();
        }
      }
    }
    return failure;
  }

  private static CacheRepository resolveCache(ScheduledTask task) {
    CacheManager cache = CacheManager.KEY.get();
    String store = task.lockStore();
    return store == null ? cache.store() : cache.store(store);
  }
}
