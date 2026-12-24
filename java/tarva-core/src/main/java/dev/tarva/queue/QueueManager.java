package dev.tarva.queue;

import dev.tarva.context.Context;
import dev.tarva.foundation.AfterCommit;
import dev.tarva.foundation.BootContext;
import dev.tarva.foundation.ServiceKey;
import dev.tarva.json.Json;
import dev.tarva.telemetry.Span;
import dev.tarva.telemetry.SpanKind;
import dev.tarva.telemetry.SpanStatus;
import dev.tarva.telemetry.TraceContext;
import dev.tarva.telemetry.Tracer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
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
  private final ConcurrentHashMap<String, Consumer<Throwable>> chainFailureCallbacks =
      new ConcurrentHashMap<>();
  private final ConcurrentHashMap<String, BatchCallbacks> batchCallbacks =
      new ConcurrentHashMap<>();
  private volatile BatchRepository batchRepository = new MemoryBatchRepository();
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
    registerInternalJobs();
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

  public QueueManager batchRepository(BatchRepository repository) {
    this.batchRepository = repository;
    return this;
  }

  public BatchRepository batches() {
    return batchRepository;
  }

  public PendingChain chain(List<?> jobs) {
    return new PendingChain(this, jobs);
  }

  public PendingBatch batch(List<?> jobs) {
    return new PendingBatch(this, jobs);
  }

  public @Nullable Batch findBatch(String id) {
    return batchRepository.find(id);
  }

  public Batch cancelBatch(String id) {
    Batch cancelled = batchRepository.cancel(id, clock.instant());
    BatchCallbacks cbs = batchCallbacks.remove(id);
    if (cbs != null) {
      cbs.fireFinishedIfFirst(cancelled);
    }
    return cancelled;
  }

  /// Dynamically appends jobs to an existing uncancelled batch.
  public Batch addToBatch(
      String batchId,
      List<?> jobs,
      @Nullable String queueOverride,
      @Nullable String connectionOverride) {
    Batch existing = batchRepository.find(batchId);
    if (existing == null) {
      throw new QueueException("unknown batch id: " + batchId);
    }
    if (existing.cancelled()) {
      return existing;
    }
    List<BatchJobPayload> payloads = serializeBatchJobs(batchId, jobs);
    Batch updated = batchRepository.addJobs(batchId, payloads.size());
    dispatchBatchPayloads(payloads, queueOverride, connectionOverride);
    return updated;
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

  /// The registration whose queue, connection, tries and backoff apply to `payload`: for a step of
  /// a chain or a job of a batch, that of the job inside.
  JobRegistration<?> policyOf(JobRegistration<?> reg, Object payload) {
    String inner =
        switch (payload) {
          case ChainPayload chain -> chain.steps().get(chain.index()).jobName();
          case BatchJobPayload batch -> batch.jobName();
          default -> null;
        };
    JobRegistration<?> found = inner != null ? findJob(inner) : null;
    return found != null ? found : reg;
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
    JobRegistration<?> policy = policyOf(reg, payload);
    String targetQueue = policy.queue() != null ? policy.queue() : defaultQueue;
    executeSync(reg, payload, targetQueue);
  }

  void dispatch(
      Object payload,
      @Nullable String queueOverride,
      @Nullable String connectionOverride,
      Duration delay,
      @Nullable Boolean afterCommitOverride) {
    JobRegistration<?> reg = jobsByType.get(payload.getClass());
    JobRegistration<?> policy = reg != null ? policyOf(reg, payload) : null;
    String targetQueue =
        queueOverride != null
            ? queueOverride
            : (policy != null && policy.queue() != null ? policy.queue() : defaultQueue);
    String targetConnection = connectionFor(policy, connectionOverride);
    boolean deferAfterCommit = resolveAfterCommit(payload, policy, afterCommitOverride);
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

    String payloadJson = JobEnvelope.encode(Json.string(payload));
    Runnable pushAction = () -> {
      Instant now = clock.instant();
      Instant availableAt = delay.isZero() ? now : now.plus(delay);
      Instant retryUntil = policy.retryUntil() != null ? now.plus(policy.retryUntil()) : null;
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

  private String connectionFor(
      @Nullable JobRegistration<?> policy, @Nullable String connectionOverride) {
    if (connectionOverride != null) {
      return connectionOverride;
    }
    return policy != null && policy.connection() != null ? policy.connection() : defaultConnection;
  }

  private void executeSync(JobRegistration<?> reg, Object payload, String queue) {
    Instant now = clock.instant();
    JobRegistration<?> policy = policyOf(reg, payload);
    Instant retryUntil = policy.retryUntil() != null ? now.plus(policy.retryUntil()) : null;
    JobContext ctx =
        new JobContext(
            UUID.randomUUID().toString(),
            reg.name(),
            queue,
            1,
            0,
            policy.maxAttempts(),
            now,
            retryUntil);
    try {
      TraceContext parentTrace = Tracer.currentContext();
      if (parentTrace != null && Tracer.KEY.isBound()) {
        Tracer tracer = Tracer.KEY.get();
        try (Span span = tracer.startSpan("job " + reg.name(), SpanKind.CONSUMER, parentTrace)) {
          span.setAttribute("messaging.system", "tarva.queue");
          span.setAttribute("messaging.destination.name", queue);
          span.setAttribute("messaging.operation.name", "process");
          span.setAttribute("messaging.message.id", ctx.jobId());
          span.setAttribute("job.name", reg.name());
          TraceContext childTrace = span.context();
          ScopedValue.where(JobContext.CURRENT, ctx)
              .where(Tracer.CURRENT, childTrace)
              .call(
                  () -> {
                    invokeSyncInContext(reg, payload, childTrace, span);
                    return null;
                  });
        }
      } else if (parentTrace != null) {
        TraceContext childTrace = parentTrace.createChild();
        ScopedValue.where(JobContext.CURRENT, ctx)
            .where(Tracer.CURRENT, childTrace)
            .call(
                () -> {
                  invokeSyncInContext(reg, payload, childTrace, null);
                  return null;
                });
      } else {
        ScopedValue.where(JobContext.CURRENT, ctx)
            .call(
                () -> {
                  invokeSyncInContext(reg, payload, null, null);
                  return null;
                });
      }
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

  private static void invokeSyncInContext(
      JobRegistration<?> reg,
      Object payload,
      @Nullable TraceContext childTrace,
      @Nullable Span span)
      throws Exception {
    if (Context.isBound()) {
      Object prevTraceId = childTrace != null ? Context.get("trace_id") : null;
      Object prevSpanId = childTrace != null ? Context.get("span_id") : null;
      if (childTrace != null) {
        Context.add("trace_id", childTrace.traceId());
        Context.add("span_id", childTrace.spanId());
      }
      try {
        reg.invoke(payload);
        if (span != null) {
          span.setStatus(SpanStatus.OK);
        }
      } catch (Throwable t) {
        if (span != null) {
          span.recordException(t);
        }
        throw t;
      } finally {
        if (childTrace != null) {
          restoreContextKey("trace_id", prevTraceId);
          restoreContextKey("span_id", prevSpanId);
        }
      }
      return;
    }
    Context.scope(
        () -> {
          if (childTrace != null) {
            Context.add("trace_id", childTrace.traceId());
            Context.add("span_id", childTrace.spanId());
          }
          try {
            reg.invoke(payload);
            if (span != null) {
              span.setStatus(SpanStatus.OK);
            }
          } catch (Throwable t) {
            if (span != null) {
              span.recordException(t);
            }
            if (t instanceof RuntimeException re) {
              throw re;
            }
            if (t instanceof Error err) {
              throw err;
            }
            throw new QueueException("synchronous job failed", t);
          }
        });
  }

  private static void restoreContextKey(String key, @Nullable Object previous) {
    if (previous == null) {
      Context.forget(key);
    } else {
      Context.add(key, previous);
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

  void dispatchChain(
      List<Object> jobs,
      @Nullable String queueOverride,
      @Nullable String connectionOverride,
      Duration delay,
      @Nullable Boolean afterCommitOverride,
      @Nullable Consumer<Throwable> failureCallback) {
    if (jobs.isEmpty()) {
      return;
    }
    List<ChainStep> steps = new ArrayList<>(jobs.size());
    for (Object job : jobs) {
      JobRegistration<?> reg = requireRegistration(job);
      steps.add(new ChainStep(reg.name(), Json.string(job)));
    }
    String chainId = UUID.randomUUID().toString();
    if (failureCallback != null) {
      chainFailureCallbacks.put(chainId, failureCallback);
    }
    ChainPayload first =
        new ChainPayload(chainId, steps, 0, queueOverride, connectionOverride);
    dispatch(first, queueOverride, connectionOverride, delay, afterCommitOverride);
  }

  Batch dispatchBatch(
      String name,
      List<Object> jobs,
      boolean allowFailures,
      @Nullable String queueOverride,
      @Nullable String connectionOverride,
      BatchCallbacks callbacks) {
    String batchId = UUID.randomUUID().toString();
    List<BatchJobPayload> payloads = serializeBatchJobs(batchId, jobs);
    Batch batch =
        batchRepository.create(batchId, name, payloads.size(), allowFailures, clock.instant());
    if (payloads.isEmpty()) {
      callbacks.fireFinishedIfFirst(batch);
      return batch;
    }
    if (!callbacks.isEmpty()) {
      batchCallbacks.put(batchId, callbacks);
    }
    dispatchBatchPayloads(payloads, queueOverride, connectionOverride);
    Batch latest = batchRepository.find(batchId);
    return latest != null ? latest : batch;
  }

  private List<BatchJobPayload> serializeBatchJobs(String batchId, List<?> jobs) {
    List<BatchJobPayload> payloads = new ArrayList<>(jobs.size());
    for (Object job : jobs) {
      JobRegistration<?> reg = requireRegistration(job);
      payloads.add(new BatchJobPayload(batchId, reg.name(), Json.string(job)));
    }
    return payloads;
  }

  private void dispatchBatchPayloads(
      List<BatchJobPayload> payloads,
      @Nullable String queueOverride,
      @Nullable String connectionOverride) {
    for (BatchJobPayload payload : payloads) {
      String connection = connectionFor(findJob(payload.jobName()), connectionOverride);
      if (driver(connection) instanceof SyncQueueDriver) {
        try {
          dispatch(payload, queueOverride, connectionOverride, Duration.ZERO, null);
        } catch (RuntimeException ignored) {
          // Failure already recorded and onFailure/finallyDo hooks invoked by executeSync.
        }
      } else {
        dispatch(payload, queueOverride, connectionOverride, Duration.ZERO, null);
      }
    }
  }

  private void registerInternalJobs() {
    JobDefinitionBuilder<ChainPayload> chainBuilder = new JobDefinitionBuilder<>(ChainPayload.class);
    chainBuilder
        .name("tarva.chain")
        .tries(1)
        .handle(this::handleChainStep)
        .failed(this::handleChainFailure);
    registerJob(chainBuilder.build());

    JobDefinitionBuilder<BatchJobPayload> batchBuilder =
        new JobDefinitionBuilder<>(BatchJobPayload.class);
    batchBuilder
        .name("tarva.batch.job")
        .tries(1)
        .handle(this::handleBatchJob)
        .failed(this::handleBatchFailure);
    registerJob(batchBuilder.build());
  }

  private void handleChainStep(ChainPayload payload) throws Exception {
    ChainStep step = payload.steps().get(payload.index());
    JobRegistration<?> reg = findJob(step.jobName());
    if (reg == null) {
      throw new QueueException("unregistered job in chain: " + step.jobName());
    }
    Object inner = Json.read(step.payloadJson().getBytes(StandardCharsets.UTF_8), reg.payloadType());
    reg.invoke(inner);
    if (JobContext.isBound() && (JobContext.current().isFailed() || JobContext.current().isReleased())) {
      return;
    }
    int nextIndex = payload.index() + 1;
    if (nextIndex < payload.steps().size()) {
      ChainPayload next =
          new ChainPayload(
              payload.chainId(),
              payload.steps(),
              nextIndex,
              payload.queue(),
              payload.connection());
      dispatch(next, payload.queue(), payload.connection(), Duration.ZERO, null);
    } else {
      chainFailureCallbacks.remove(payload.chainId());
    }
  }

  private void handleChainFailure(ChainPayload payload, Throwable error) {
    ChainStep step = payload.steps().get(payload.index());
    JobRegistration<?> reg = findJob(step.jobName());
    if (reg != null) {
      try {
        Object inner =
            Json.read(step.payloadJson().getBytes(StandardCharsets.UTF_8), reg.payloadType());
        invokeFailureHook(reg, inner, error);
      } catch (Exception ignored) {
      }
    }
    Consumer<Throwable> callback = chainFailureCallbacks.remove(payload.chainId());
    if (callback != null) {
      callback.accept(error);
    }
  }

  private void handleBatchJob(BatchJobPayload payload) throws Exception {
    Batch current = batchRepository.find(payload.batchId());
    if (current == null || current.cancelled()) {
      return;
    }
    JobRegistration<?> reg = findJob(payload.jobName());
    if (reg == null) {
      throw new QueueException("unregistered job in batch: " + payload.jobName());
    }
    Object inner = Json.read(payload.payloadJson().getBytes(StandardCharsets.UTF_8), reg.payloadType());
    reg.invoke(inner);
    if (JobContext.isBound() && (JobContext.current().isFailed() || JobContext.current().isReleased())) {
      return;
    }
    Batch updated = batchRepository.recordSuccess(payload.batchId(), clock.instant());
    BatchCallbacks cbs = batchCallbacks.get(payload.batchId());
    if (cbs != null) {
      cbs.fireProgress(updated);
      if (updated.finished()) {
        batchCallbacks.remove(payload.batchId());
        cbs.fireFinishedIfFirst(updated);
      }
    }
  }

  private void handleBatchFailure(BatchJobPayload payload, Throwable error) {
    JobRegistration<?> reg = findJob(payload.jobName());
    if (reg != null) {
      try {
        Object inner =
            Json.read(payload.payloadJson().getBytes(StandardCharsets.UTF_8), reg.payloadType());
        invokeFailureHook(reg, inner, error);
      } catch (Exception ignored) {
      }
    }
    String jobId = JobContext.isBound() ? JobContext.current().jobId() : UUID.randomUUID().toString();
    Batch updated = batchRepository.recordFailure(payload.batchId(), jobId, clock.instant());
    BatchCallbacks cbs = batchCallbacks.get(payload.batchId());
    if (cbs != null) {
      cbs.fireFailure(updated, error);
      if (updated.finished()) {
        batchCallbacks.remove(payload.batchId());
        cbs.fireFinishedIfFirst(updated);
      }
    }
  }

  void installFake(@Nullable QueueFake queueFake) {
    this.fake = queueFake;
  }
}
