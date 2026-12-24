package dev.tarva.schedule;

import dev.tarva.cache.CacheLock;
import dev.tarva.cache.CacheManager;
import dev.tarva.cache.CacheRepository;
import dev.tarva.foundation.Application;
import dev.tarva.foundation.BootContext;
import dev.tarva.foundation.Current;
import dev.tarva.foundation.ServiceKey;
import dev.tarva.process.ProcessRunner;
import dev.tarva.process.Processes;
import dev.tarva.queue.Queue;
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
import java.util.function.UnaryOperator;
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

  /// Schedules an external process under an explicit task `name`. It is stopped after 60 seconds:
  /// see [#exec(String, List, UnaryOperator)] for commands that take longer.
  public ScheduledTask exec(String name, List<String> command) {
    return exec(name, command, UnaryOperator.identity());
  }

  /// Schedules an external process with options such as
  /// `process -> process.timeout(Duration.ofHours(2)).dir("/srv/app")`.
  public ScheduledTask exec(
      String name, List<String> command, UnaryOperator<ProcessRunner> configure) {
    List<String> cmd = List.copyOf(command);
    if (cmd.isEmpty()) {
      throw new IllegalArgumentException("command must not be empty");
    }
    return call(name, () -> configure.apply(Processes.ensureSuccessful()).run(cmd));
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
  ///
  /// Each due task gets its own virtual thread, so tasks run concurrently: one slow task (a
  /// remote queue push, a long callback) never delays another, and the tick takes as long as its
  /// slowest task rather than the sum of them all. The filters, overlap and one-server locks of a
  /// task are evaluated on that task's thread too. Returns when every task has finished, except
  /// `runInBackground()` tasks, which are only waited for until they have passed their filters
  /// and locks and started; [#awaitBackground(Duration)] waits for those.
  public ScheduleRunResult runDue(Instant now) {
    List<CompletableFuture<ScheduleTaskOutcome>> pending = new ArrayList<>(tasks.size());
    for (ScheduledTask task : tasks) {
      if (task.isDue(now)) {
        pending.add(start(task, now));
      } else {
        pending.add(
            CompletableFuture.completedFuture(
                outcome(task, ScheduleTaskStatus.SKIPPED_NOT_DUE, Duration.ZERO, null)));
      }
    }
    List<ScheduleTaskOutcome> outcomes = new ArrayList<>(pending.size());
    for (CompletableFuture<ScheduleTaskOutcome> future : pending) {
      outcomes.add(future.join());
    }
    return new ScheduleRunResult(now, outcomes);
  }

  /// The result of a tick another instance claimed: due tasks are `SKIPPED_OTHER_SERVER`, the
  /// rest `SKIPPED_NOT_DUE`. Filters are not evaluated, since this instance runs nothing.
  ScheduleRunResult claimedElsewhere(Instant now) {
    List<ScheduleTaskOutcome> outcomes = new ArrayList<>(tasks.size());
    for (ScheduledTask task : tasks) {
      ScheduleTaskStatus status =
          task.isDue(now)
              ? ScheduleTaskStatus.SKIPPED_OTHER_SERVER
              : ScheduleTaskStatus.SKIPPED_NOT_DUE;
      outcomes.add(outcome(task, status, Duration.ZERO, null));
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

  /// Starts `task` on its own virtual thread. The returned future completes with the task's
  /// outcome: once it finishes, or for a background task once it has started.
  private CompletableFuture<ScheduleTaskOutcome> start(ScheduledTask task, Instant now) {
    CompletableFuture<ScheduleTaskOutcome> result = new CompletableFuture<>();
    Runnable work = () -> {
      try {
        evaluateAndRun(task, now, result);
      } catch (Throwable t) {
        // Filters and locks can throw too (a `when` callback, an unreachable cache store).
        LOG.atError()
            .setMessage("scheduled task failed")
            .addKeyValue("task", task.name())
            .addKeyValue("expression", task.expression())
            .setCause(t)
            .log();
        result.complete(outcome(task, ScheduleTaskStatus.FAILED, Duration.ZERO, t));
      }
    };
    if (Current.hasApp()) {
      Application app = Current.app();
      app.background(work);
    } else {
      Thread.startVirtualThread(work);
    }
    return result;
  }

  private void evaluateAndRun(
      ScheduledTask task, Instant now, CompletableFuture<ScheduleTaskOutcome> result) {
    if (!task.passesFilters(now, environment)) {
      result.complete(outcome(task, ScheduleTaskStatus.SKIPPED_FILTER, Duration.ZERO, null));
      return;
    }

    CacheLock overlapLock = null;
    if (task.isWithoutOverlapping()) {
      CacheRepository cache = resolveCache(task);
      String key = "schedule:overlap:" + task.mutexKey();
      CacheLock lock = cache.lock(key, task.overlapExpiresAfter());
      if (!lock.acquire()) {
        LOG.atInfo()
            .setMessage("scheduled task skipped due to overlap")
            .addKeyValue("task", task.name())
            .addKeyValue("expression", task.expression())
            .log();
        result.complete(outcome(task, ScheduleTaskStatus.SKIPPED_OVERLAP, Duration.ZERO, null));
        return;
      }
      overlapLock = lock;
    }

    try {
      if (task.isOnOneServer() && !claimMinute(task, now)) {
        LOG.atInfo()
            .setMessage("scheduled task skipped because another server claimed this minute")
            .addKeyValue("task", task.name())
            .addKeyValue("expression", task.expression())
            .log();
        result.complete(
            outcome(task, ScheduleTaskStatus.SKIPPED_OTHER_SERVER, Duration.ZERO, null));
        releaseQuietly(task, overlapLock);
        return;
      }
    } catch (RuntimeException e) {
      releaseQuietly(task, overlapLock);
      throw e;
    }

    if (task.isRunInBackground()) {
      CompletableFuture<Void> done = new CompletableFuture<>();
      backgroundTasks.add(done);
      result.complete(
          outcome(task, ScheduleTaskStatus.RUNNING_IN_BACKGROUND, Duration.ZERO, null));
      try {
        executeWithHooks(task, overlapLock);
      } finally {
        done.complete(null);
        backgroundTasks.remove(done);
      }
      return;
    }

    long started = System.nanoTime();
    Throwable error;
    try {
      error = executeWithHooks(task, overlapLock);
    } catch (Throwable t) {
      error = t;
    }
    Duration elapsed = Duration.ofNanos(System.nanoTime() - started);
    result.complete(
        error == null
            ? outcome(task, ScheduleTaskStatus.RAN, elapsed, null)
            : outcome(task, ScheduleTaskStatus.FAILED, elapsed, error));
  }

  private static boolean claimMinute(ScheduledTask task, Instant now) {
    CacheRepository cache = resolveCache(task);
    long epochMinute = now.getEpochSecond() / 60L;
    String key = "schedule:one-server:" + task.mutexKey() + ":" + epochMinute;
    return cache.lock(key, ONE_SERVER_LOCK_TTL).acquire();
  }

  private static void releaseQuietly(ScheduledTask task, @Nullable CacheLock lock) {
    if (lock == null) {
      return;
    }
    try {
      lock.release();
    } catch (RuntimeException e) {
      LOG.atWarn()
          .setMessage("scheduled task overlap lock release failed")
          .addKeyValue("task", task.name())
          .setCause(e)
          .log();
    }
  }

  private static ScheduleTaskOutcome outcome(
      ScheduledTask task, ScheduleTaskStatus status, Duration elapsed, @Nullable Throwable error) {
    return new ScheduleTaskOutcome(task.name(), task.expression(), status, elapsed, error);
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
