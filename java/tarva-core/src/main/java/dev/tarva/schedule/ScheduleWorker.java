package dev.tarva.schedule;

import dev.tarva.cache.CacheManager;
import dev.tarva.cache.CacheRepository;
import dev.tarva.foundation.Application;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/// Runs the application's [Schedule] once a minute, inside a running application or as the
/// `schedule:work` command.
///
/// Started with [#start()], the worker shares the process, and so the memory, of the app it
/// runs in: there is no second JVM to pay for just to fire the schedule. Each minute's tick runs
/// on its own virtual thread and each due task on another (see [Schedule#runDue(Instant)]), so
/// the clock loop never waits for a task and a slow task never delays another.
///
/// ```java
/// var app = Application.configure(env)...build();
/// app.serve();
/// var scheduler = ScheduleWorker.of(app).lockAcrossInstances().start();
/// ```
///
/// With [#lockAcrossInstances()] every instance runs a worker, but only one runs each minute: the
/// first to claim that minute in the cache. Use a store every instance shares (Redis, database);
/// an in-memory store only coordinates workers within one process. The claim is per minute, not a
/// standing leader lease, so when an instance dies the next minute is simply claimed by another.
/// If the cache cannot be reached the tick is skipped, never run on every instance. To spread the
/// work itself across instances, have the task dispatch a job: the queue workers on every instance
/// share it.
///
/// The app's [Application#close()] stops a started worker and waits for ticks still running.
public final class ScheduleWorker implements AutoCloseable {

  private static final Logger LOG = LoggerFactory.getLogger(ScheduleWorker.class);
  private static final Duration TICK_LOCK_TTL = Duration.ofMinutes(2);
  private static final String TICK_LOCK_PREFIX = "schedule:tick:";

  private final Application app;
  private final AtomicBoolean started = new AtomicBoolean();
  private final AtomicBoolean stopping = new AtomicBoolean();
  private final List<CompletableFuture<Void>> inFlight = new CopyOnWriteArrayList<>();
  private boolean lockAcrossInstances;
  private @Nullable String lockStore;
  private int maxTicks;
  private Duration pollInterval = Duration.ofMillis(500);
  private @Nullable Consumer<ScheduleRunResult> onTick;
  private volatile @Nullable Thread loopThread;

  private ScheduleWorker(Application app) {
    this.app = app;
  }

  /// A worker for `app`'s [Schedule], running every minute on this instance until stopped.
  public static ScheduleWorker of(Application app) {
    return new ScheduleWorker(app);
  }

  /// Runs each minute on one instance only, claimed through the default cache store.
  public ScheduleWorker lockAcrossInstances() {
    ensureNotStarted();
    this.lockAcrossInstances = true;
    this.lockStore = null;
    return this;
  }

  /// Runs each minute on one instance only, claimed through the named cache store.
  public ScheduleWorker lockAcrossInstances(String cacheStore) {
    ensureNotStarted();
    this.lockAcrossInstances = true;
    this.lockStore = cacheStore;
    return this;
  }

  /// Stops after `ticks` minutes; `0`, the default, runs until stopped.
  public ScheduleWorker maxTicks(int ticks) {
    ensureNotStarted();
    if (ticks < 0) {
      throw new IllegalArgumentException("maxTicks must not be negative");
    }
    this.maxTicks = ticks;
    return this;
  }

  /// Called with each minute's result once its tasks are done (or, for `runInBackground()`
  /// tasks, started). A minute another instance claimed reports its due tasks as
  /// `SKIPPED_OTHER_SERVER`.
  public ScheduleWorker onTick(Consumer<ScheduleRunResult> listener) {
    ensureNotStarted();
    this.onTick = listener;
    return this;
  }

  /// How often the loop reads the clock; tests shorten it.
  ScheduleWorker pollEvery(Duration interval) {
    ensureNotStarted();
    this.pollInterval = interval;
    return this;
  }

  /// Starts the worker on its own virtual thread and returns at once. Closing the app stops it.
  public ScheduleWorker start() {
    markStarted();
    Thread thread = Thread.ofVirtual().name("tarva-schedule").unstarted(this::loop);
    loopThread = thread;
    app.onClose(this::close);
    thread.start();
    return this;
  }

  /// Runs the worker on the calling thread until [#stop()], an interrupt, or `maxTicks`; then
  /// waits for ticks still running.
  public void run() {
    markStarted();
    loop();
  }

  /// Asks the loop to stop; ticks already running finish. Does not wait: see [#close()].
  public void stop() {
    stopping.set(true);
    Thread thread = loopThread;
    if (thread != null) {
      thread.interrupt();
    }
  }

  /// Stops the worker and waits for the loop and every tick still running. Idempotent.
  @Override
  public void close() {
    stop();
    Thread thread = loopThread;
    if (thread != null && thread != Thread.currentThread()) {
      try {
        thread.join();
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
    }
    awaitTicks();
  }

  private void loop() {
    long lastMinute = Long.MIN_VALUE;
    int ticks = 0;
    try {
      while (!stopping.get()) {
        Instant now = app.clock().instant();
        long minute = Math.floorDiv(now.getEpochSecond(), 60L);
        if (minute != lastMinute) {
          lastMinute = minute;
          tick(now);
          ticks++;
          if (maxTicks > 0 && ticks >= maxTicks) {
            break;
          }
        }
        try {
          Thread.sleep(pollInterval);
        } catch (InterruptedException e) {
          if (!stopping.get()) {
            Thread.currentThread().interrupt();
          }
          break;
        }
      }
    } finally {
      awaitTicks();
    }
  }

  /// Runs one minute on a virtual thread without blocking the loop.
  private void tick(Instant now) {
    CompletableFuture<Void> done = new CompletableFuture<>();
    inFlight.add(done);
    Runnable work = () -> {
      try {
        Schedule schedule = Schedule.KEY.get();
        ScheduleRunResult result =
            claim(now) ? schedule.runDue(now) : schedule.claimedElsewhere(now);
        Consumer<ScheduleRunResult> listener = onTick;
        if (listener != null) {
          listener.accept(result);
        }
      } catch (RuntimeException e) {
        LOG.atError().setMessage("schedule tick failed").addKeyValue("at", now).setCause(e).log();
      } finally {
        inFlight.remove(done);
        done.complete(null);
      }
    };
    try {
      app.background(work);
    } catch (RejectedExecutionException e) {
      inFlight.remove(done);
      done.complete(null);
      LOG.atWarn().setMessage("schedule tick not started: app is closing").addKeyValue("at", now)
          .log();
    }
  }

  /// Whether this instance runs the minute of `now`: always, unless locking across instances.
  private boolean claim(Instant now) {
    if (!lockAcrossInstances) {
      return true;
    }
    try {
      CacheManager cache = CacheManager.KEY.get();
      String store = lockStore;
      CacheRepository repository = store == null ? cache.store() : cache.store(store);
      long minute = Math.floorDiv(now.getEpochSecond(), 60L);
      return repository.lock(TICK_LOCK_PREFIX + minute, TICK_LOCK_TTL).acquire();
    } catch (RuntimeException e) {
      LOG.atError()
          .setMessage("could not claim the schedule tick; skipping it so no task runs twice")
          .addKeyValue("at", now)
          .setCause(e)
          .log();
      return false;
    }
  }

  private void awaitTicks() {
    CompletableFuture.allOf(inFlight.toArray(new CompletableFuture<?>[0])).join();
  }

  private void markStarted() {
    if (!started.compareAndSet(false, true)) {
      throw new IllegalStateException("schedule worker already started");
    }
  }

  private void ensureNotStarted() {
    if (started.get()) {
      throw new IllegalStateException("configure the schedule worker before starting it");
    }
  }
}
