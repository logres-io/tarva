package io.belac.larajava.queue;

import io.belac.larajava.foundation.AfterCommit;
import io.belac.larajava.foundation.BootContext;
import io.belac.larajava.foundation.ServiceKey;
import io.belac.larajava.json.Json;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/// Manages named [QueueDriver] connections, registered job definitions, transaction `afterCommit`
/// deferral, synchronous execution, and per-application [QueueFake] isolation. Bound via
/// [QueueManager#KEY].
public final class QueueManager {

  public static final ServiceKey<QueueManager> KEY = ServiceKey.create("queue");

  private static final Logger LOG = LoggerFactory.getLogger(QueueManager.class);

  private final String defaultConnection;
  private final String defaultQueue;
  private final boolean defaultAfterCommit;
  private final InstantSource clock;
  private final ConcurrentHashMap<String, QueueDriver> drivers = new ConcurrentHashMap<>();
  private final ConcurrentHashMap<Class<?>, JobRegistration<?>> jobsByType =
      new ConcurrentHashMap<>();
  private final ConcurrentHashMap<String, JobRegistration<?>> jobsByName =
      new ConcurrentHashMap<>();
  private volatile @Nullable QueueFake fake;

  public QueueManager(
      String defaultConnection,
      String defaultQueue,
      boolean defaultAfterCommit,
      InstantSource clock) {
    this.defaultConnection = defaultConnection;
    this.defaultQueue = defaultQueue;
    this.defaultAfterCommit = defaultAfterCommit;
    this.clock = clock;
  }

  public static QueueManagerBuilder builder() {
    return new QueueManagerBuilder();
  }

  public static QueueManager boot(BootContext ctx) {
    return builder().boot().apply(ctx);
  }

  public QueueManager registerDriver(String name, QueueDriver driver) {
    drivers.put(name, driver);
    return this;
  }

  public QueueManager registerJob(JobRegistration<?> registration) {
    JobRegistration<?> prevByType = jobsByType.putIfAbsent(registration.payloadType(), registration);
    if (prevByType != null) {
      throw new IllegalStateException(
          "duplicate job registration for payload type " + registration.payloadType().getName());
    }
    JobRegistration<?> prevByName = jobsByName.putIfAbsent(registration.name(), registration);
    if (prevByName != null) {
      jobsByType.remove(registration.payloadType(), registration);
      throw new IllegalStateException("duplicate job registration for name '" + registration.name() + "'");
    }
    return this;
  }

  /// Registers `registration` only if neither its payload type nor name is already registered.
  public QueueManager registerJobIfAbsent(JobRegistration<?> registration) {
    if (jobsByType.containsKey(registration.payloadType())
        || jobsByName.containsKey(registration.name())) {
      return this;
    }
    if (jobsByType.putIfAbsent(registration.payloadType(), registration) == null) {
      if (jobsByName.putIfAbsent(registration.name(), registration) != null) {
        jobsByType.remove(registration.payloadType(), registration);
      }
    }
    return this;
  }

  public String defaultConnection() {
    return defaultConnection;
  }

  public String defaultQueue() {
    return defaultQueue;
  }

  public InstantSource clock() {
    return clock;
  }

  public QueueDriver driver() {
    return driver(defaultConnection);
  }

  public QueueDriver driver(String name) {
    QueueDriver d = drivers.get(name);
    if (d == null) {
      throw new IllegalStateException(
          "queue connection '" + name + "' is not configured (available: " + drivers.keySet() + ")");
    }
    return d;
  }

  public @Nullable JobRegistration<?> findJob(String name) {
    return jobsByName.get(name);
  }

  public @Nullable JobRegistration<?> findJob(Class<?> payloadType) {
    return jobsByType.get(payloadType);
  }

  public PendingDispatch of(Object payload) {
    return new PendingDispatch(this, payload);
  }

  public void dispatch(Object payload) {
    dispatch(payload, null, null, Duration.ZERO, null);
  }

  public void dispatchAfter(Duration delay, Object payload) {
    if (delay.isNegative()) {
      throw new IllegalArgumentException("delay must not be negative");
    }
    dispatch(payload, null, null, delay, null);
  }

  /// Executes `payload` synchronously right now in the caller's scope, bypassing async drivers.
  public void dispatchSync(Object payload) {
    JobRegistration<?> reg = requireRegistration(payload);
    String targetQueue = reg.queue() != null ? reg.queue() : defaultQueue;
    executeSync(reg, payload, targetQueue);
  }

  void dispatch(
      Object payload,
      @Nullable String queueOverride,
      @Nullable String connectionOverride,
      Duration delay,
      @Nullable Boolean afterCommitOverride) {
    JobRegistration<?> reg = jobsByType.get(payload.getClass());
    String targetQueue =
        queueOverride != null
            ? queueOverride
            : (reg != null && reg.queue() != null ? reg.queue() : defaultQueue);
    String targetConnection =
        connectionOverride != null
            ? connectionOverride
            : (reg != null && reg.connection() != null ? reg.connection() : defaultConnection);
    boolean deferAfterCommit = resolveAfterCommit(payload, reg, afterCommitOverride);
    String jobName = reg != null ? reg.name() : payload.getClass().getName();

    QueueFake activeFake = fake;
    if (activeFake != null && activeFake.intercepts(payload)) {
      DispatchedJob record =
          new DispatchedJob(payload, jobName, targetQueue, targetConnection, delay);
      if (deferAfterCommit && AfterCommit.isActive()) {
        AfterCommit.runOrDefer(() -> activeFake.record(record));
      } else {
        activeFake.record(record);
      }
      return;
    }

    if (reg == null) {
      throw new QueueException("unregistered job payload type: " + payload.getClass().getName());
    }
    QueueDriver targetDriver = driver(targetConnection);

    if (targetDriver instanceof SyncQueueDriver) {
      Runnable runNow = () -> executeSync(reg, payload, targetQueue);
      if (deferAfterCommit && AfterCommit.isActive()) {
        AfterCommit.runOrDefer(runNow);
      } else {
        runNow.run();
      }
      return;
    }

    String payloadJson = Json.string(payload);
    Runnable pushAction = () -> {
      Instant now = clock.instant();
      Instant availableAt = delay.isZero() ? now : now.plus(delay);
      Instant retryUntil = reg.retryUntil() != null ? now.plus(reg.retryUntil()) : null;
      String id = targetDriver.push(targetQueue, reg.name(), payloadJson, availableAt, retryUntil);
      LOG.atDebug()
          .setMessage("job dispatched")
          .addKeyValue("job", reg.name())
          .addKeyValue("job_id", id)
          .addKeyValue("connection", targetConnection)
          .addKeyValue("queue", targetQueue)
          .addKeyValue("delay_ms", delay.toMillis())
          .log();
    };
    if (deferAfterCommit && AfterCommit.isActive()) {
      AfterCommit.runOrDefer(pushAction);
    } else {
      pushAction.run();
    }
  }

  private void executeSync(JobRegistration<?> reg, Object payload, String queue) {
    Instant now = clock.instant();
    Instant retryUntil = reg.retryUntil() != null ? now.plus(reg.retryUntil()) : null;
    JobContext ctx =
        new JobContext(
            UUID.randomUUID().toString(),
            reg.name(),
            queue,
            1,
            0,
            reg.maxAttempts(),
            now,
            retryUntil);
    try {
      ScopedValue.where(JobContext.CURRENT, ctx)
          .call(
              () -> {
                reg.invoke(payload);
                return null;
              });
      if (ctx.isFailed()) {
        Throwable err = ctx.failure();
        if (err != null) {
          invokeFailureHook(reg, payload, err);
          rethrow(err);
        }
      }
    } catch (Exception e) {
      invokeFailureHook(reg, payload, e);
      rethrow(e);
    }
  }

  private boolean resolveAfterCommit(
      Object payload,
      @Nullable JobRegistration<?> reg,
      @Nullable Boolean afterCommitOverride) {
    if (afterCommitOverride != null) {
      return afterCommitOverride;
    }
    if (reg != null && reg.afterCommit() != null) {
      return reg.afterCommit();
    }
    if (payload instanceof AtDispatchJob) {
      return false;
    }
    return defaultAfterCommit;
  }

  private JobRegistration<?> requireRegistration(Object payload) {
    JobRegistration<?> reg = jobsByType.get(payload.getClass());
    if (reg == null) {
      throw new QueueException("unregistered job payload type: " + payload.getClass().getName());
    }
    return reg;
  }

  private static void invokeFailureHook(
      JobRegistration<?> reg, Object payload, Throwable error) {
    try {
      reg.invokeFailed(payload, error);
    } catch (Exception hookError) {
      LOG.atError()
          .setMessage("job failure handler threw")
          .addKeyValue("job", reg.name())
          .setCause(hookError)
          .log();
    }
  }

  private static void rethrow(Throwable err) {
    if (err instanceof RuntimeException re) {
      throw re;
    }
    if (err instanceof Error e) {
      throw e;
    }
    throw new QueueException("synchronous job failed", err);
  }

  void installFake(@Nullable QueueFake queueFake) {
    this.fake = queueFake;
  }
}
