package dev.tarva.queue;

import dev.tarva.context.Context;
import dev.tarva.foundation.Application;
import dev.tarva.json.Json;
import dev.tarva.rate.TooManyAttemptsException;
import dev.tarva.telemetry.Span;
import dev.tarva.telemetry.SpanKind;
import dev.tarva.telemetry.SpanStatus;
import dev.tarva.telemetry.TraceContext;
import dev.tarva.telemetry.Tracer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/// Consumes queued jobs from a [QueueDriver] in queue-priority order, running each job with the
/// [Application] services and [JobContext] bound via [ScopedValue]. Handles retry backoff,
/// [TooManyAttemptsException] rate-limit releases, `maxAttempts` / `maxExceptions` / `retryUntil`,
/// failed-job recording, and virtual-thread concurrency.
public final class QueueWorker {

  private static final Logger LOG = LoggerFactory.getLogger(QueueWorker.class);

  private final Application app;
  private final WorkerOptions options;
  private final AtomicBoolean stopping = new AtomicBoolean();

  private QueueWorker(Application app, WorkerOptions options) {
    this.app = app;
    this.options = options;
  }

  /// Creates a worker using the application's default connection, queue, and `QUEUE_RETRY_AFTER`.
  public static QueueWorker of(Application app) {
    String defaultQueue = app.config().string("queue.default", "default");
    int retryAfterSecs = app.config().integer("queue.retry_after", 90);
    WorkerOptions opts =
        WorkerOptions.defaults()
            .withQueues(defaultQueue)
            .withRetryAfter(Duration.ofSeconds(Math.max(1, retryAfterSecs)));
    return new QueueWorker(app, opts);
  }

  /// Creates a worker with explicit [WorkerOptions].
  public static QueueWorker of(Application app, WorkerOptions options) {
    return new QueueWorker(app, options);
  }

  /// Signals the worker loop to exit gracefully after finishing any in-flight jobs.
  public void stop() {
    stopping.set(true);
  }

  /// Polls configured queues in priority order and processes at most one job. Returns `true` if a
  /// job was popped and processed, or `false` if all queues had no due jobs.
  public boolean processNext() {
    boolean[] ran = new boolean[1];
    app.run(
        () -> {
          QueueManager manager = QueueManager.KEY.get();
          QueueDriver driver =
              options.connection() != null
                  ? manager.driver(options.connection())
                  : manager.driver();
          for (String queue : options.queues()) {
            QueuedJob job = driver.pop(queue, options.retryAfter());
            if (job != null) {
              processJob(manager, driver, job);
              ran[0] = true;
              return;
            }
          }
        });
    return ran[0];
  }

  /// Processes due jobs until all configured queues are empty and returns the count processed.
  public int drain() {
    int count = 0;
    while (!stopping.get() && processNext()) {
      count++;
      if (options.maxJobs() > 0 && count >= options.maxJobs()) {
        break;
      }
    }
    return count;
  }

  /// Runs the worker loop until [#stop()] is called, `maxJobs` is reached, `maxTime` elapses, or
  /// `stopWhenEmpty` triggers. Uses virtual threads from [Application#threads()] when
  /// `concurrency > 1`.
  public void run() {
    Instant startedAt = app.clock().instant();
    AtomicInteger processed = new AtomicInteger();
    if (options.concurrency() <= 1) {
      workerLoop(startedAt, processed);
      return;
    }
    List<Future<?>> futures = new ArrayList<>(options.concurrency());
    for (int i = 0; i < options.concurrency(); i++) {
      futures.add(app.threads().io().submit(() -> workerLoop(startedAt, processed)));
    }
    for (Future<?> f : futures) {
      try {
        f.get();
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        stopping.set(true);
      } catch (ExecutionException e) {
        LOG.atError().setMessage("queue worker thread failed").setCause(e.getCause()).log();
      }
    }
  }

  private void workerLoop(Instant startedAt, AtomicInteger processed) {
    while (!stopping.get() && !Thread.currentThread().isInterrupted()) {
      if (options.maxTime().compareTo(Duration.ZERO) > 0
          && !app.clock().instant().isBefore(startedAt.plus(options.maxTime()))) {
        return;
      }
      if (options.maxJobs() > 0 && processed.get() >= options.maxJobs()) {
        return;
      }
      boolean didWork;
      try {
        didWork = processNext();
      } catch (RuntimeException e) {
        if (options.stopWhenEmpty()) {
          throw e;
        }
        // The queue's database or server may be back soon.
        LOG.atError().setMessage("queue worker could not reach the queue").setCause(e).log();
        didWork = false;
      }
      if (didWork) {
        int total = processed.incrementAndGet();
        if (options.maxJobs() > 0 && total >= options.maxJobs()) {
          stopping.set(true);
          return;
        }
      } else {
        if (options.stopWhenEmpty()) {
          return;
        }
        sleepIdle();
      }
    }
  }

  private void sleepIdle() {
    long sleepMs = options.sleep().toMillis();
    if (sleepMs <= 0) {
      return;
    }
    long deadline = System.nanoTime() + options.sleep().toNanos();
    while (!stopping.get()) {
      long remainingMs = (deadline - System.nanoTime()) / 1_000_000L;
      if (remainingMs <= 0) {
        return;
      }
      try {
        Thread.sleep(Math.min(50L, remainingMs));
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        stopping.set(true);
        return;
      }
    }
  }

  private void processJob(QueueManager manager, QueueDriver driver, QueuedJob job) {
    JobRegistration<?> reg = manager.findJob(job.name());
    if (reg == null) {
      QueueException err = new QueueException("unregistered job name: " + job.name());
      driver.fail(job, err);
      LOG.atError()
          .setMessage("unregistered job failed")
          .addKeyValue("job", job.name())
          .addKeyValue("job_id", job.id())
          .addKeyValue("queue", job.queue())
          .log();
      return;
    }

    JobEnvelope envelope;
    Object payload;
    try {
      envelope = JobEnvelope.decode(job.payloadJson());
      payload =
          Json.read(envelope.payloadJson().getBytes(StandardCharsets.UTF_8), reg.payloadType());
    } catch (Exception e) {
      driver.fail(job, e);
      LOG.atError()
          .setMessage("job payload deserialization failed")
          .addKeyValue("job", job.name())
          .addKeyValue("job_id", job.id())
          .addKeyValue("queue", job.queue())
          .setCause(e)
          .log();
      return;
    }

    JobRegistration<?> policy = manager.policyOf(reg, payload);
    JobContext ctx =
        new JobContext(
            job.id(),
            job.name(),
            job.queue(),
            job.attempts(),
            job.exceptions(),
            policy.maxAttempts(),
            job.createdAt(),
            job.retryUntil());
    JobRun run = new JobRun(driver, reg, policy, job, envelope, payload, ctx);

    if (isPastItsAttempts(manager.clock().instant(), policy, job)) {
      // Earlier attempts ended without a result, for example because the job stopped the worker.
      failJob(run, new MaxAttemptsExceededException(job.name(), job.attempts() - 1));
      return;
    }

    TraceContext parentTrace = TraceContext.parseTraceparent(envelope.traceparent());
    try {
      invokeWithContextAndTrace(reg, job, payload, ctx, envelope, parentTrace);
      handleReturn(manager, run);
    } catch (TooManyAttemptsException throttled) {
      handleRateLimited(manager, run, throttled);
    } catch (Throwable error) {
      handleFailure(manager, run, error);
    }
  }

  private static boolean isPastItsAttempts(
      Instant now, JobRegistration<?> policy, QueuedJob job) {
    Instant retryUntil = job.retryUntil();
    return retryUntil != null
        ? job.attempts() > 1 && now.isAfter(retryUntil)
        : job.attempts() > policy.maxAttempts();
  }

  private static void invokeWithContextAndTrace(
      JobRegistration<?> reg,
      QueuedJob job,
      Object payload,
      JobContext ctx,
      JobEnvelope envelope,
      @Nullable TraceContext parentTrace)
      throws Exception {
    if (parentTrace == null) {
      ScopedValue.where(JobContext.CURRENT, ctx)
          .call(
              () ->
                  Context.scope(
                      envelope.visible(),
                      envelope.hidden(),
                      () -> {
                        reg.invoke(payload);
                        return null;
                      }));
      return;
    }
    if (Tracer.KEY.isBound()) {
      Tracer tracer = Tracer.KEY.get();
      try (Span span = tracer.startSpan("job " + job.name(), SpanKind.CONSUMER, parentTrace)) {
        span.setAttribute("messaging.system", "tarva.queue");
        span.setAttribute("messaging.destination.name", job.queue());
        span.setAttribute("messaging.operation.name", "process");
        span.setAttribute("messaging.message.id", job.id());
        span.setAttribute("job.name", job.name());
        TraceContext childTrace = span.context();
        ScopedValue.where(JobContext.CURRENT, ctx)
            .where(Tracer.CURRENT, childTrace)
            .call(
                () ->
                    Context.scope(
                        envelope.visible(),
                        envelope.hidden(),
                        () -> {
                          Context.add("trace_id", childTrace.traceId());
                          Context.add("span_id", childTrace.spanId());
                          try {
                            reg.invoke(payload);
                            span.setStatus(SpanStatus.OK);
                          } catch (Throwable t) {
                            span.recordException(t);
                            throw t;
                          }
                          return null;
                        }));
      }
      return;
    }
    TraceContext childTrace = parentTrace.createChild();
    ScopedValue.where(JobContext.CURRENT, ctx)
        .where(Tracer.CURRENT, childTrace)
        .call(
            () ->
                Context.scope(
                    envelope.visible(),
                    envelope.hidden(),
                    () -> {
                      Context.add("trace_id", childTrace.traceId());
                      Context.add("span_id", childTrace.spanId());
                      reg.invoke(payload);
                      return null;
                    }));
  }

  private void handleReturn(
      QueueManager manager, JobRun run) {
    QueueDriver driver = run.driver();
    QueuedJob job = run.job();
    JobContext ctx = run.context();
    if (ctx.isFailed()) {
      Throwable err = ctx.failure() != null ? ctx.failure() : new QueueException("job failed");
      failJob(run, err);
      return;
    }
    if (ctx.isReleased()) {
      Duration delay = ctx.releaseDelay();
      if (isReleaseExhausted(manager.clock().instant(), run.policy(), job, delay)) {
        failJob(run, new MaxAttemptsExceededException(job.name(), job.attempts()));
        return;
      }
      driver.release(job, delay, job.exceptions());
      LOG.atDebug()
          .setMessage("job released by handler")
          .addKeyValue("job", job.name())
          .addKeyValue("job_id", job.id())
          .addKeyValue("queue", job.queue())
          .addKeyValue("attempts", job.attempts())
          .addKeyValue("delay_ms", delay.toMillis())
          .log();
      return;
    }
    driver.delete(job);
    LOG.atDebug()
        .setMessage("job processed")
        .addKeyValue("job", job.name())
        .addKeyValue("job_id", job.id())
        .addKeyValue("queue", job.queue())
        .addKeyValue("attempts", job.attempts())
        .log();
  }

  private void handleRateLimited(
      QueueManager manager, JobRun run, TooManyAttemptsException throttled) {
    QueuedJob job = run.job();
    Duration delay = throttled.retryAfter();
    if (isReleaseExhausted(manager.clock().instant(), run.policy(), job, delay)) {
      failJob(run, throttled);
      return;
    }
    run.driver().release(job, delay, job.exceptions());
    LOG.atInfo()
        .setMessage("job released due to rate limit")
        .addKeyValue("job", job.name())
        .addKeyValue("job_id", job.id())
        .addKeyValue("queue", job.queue())
        .addKeyValue("attempts", job.attempts())
        .addKeyValue("retry_after_ms", delay.toMillis())
        .log();
  }

  private void handleFailure(
      QueueManager manager, JobRun run, Throwable error) {
    QueuedJob job = run.job();
    JobRegistration<?> policy = run.policy();
    int nextExceptions = job.exceptions() + 1;
    Duration delay = policy.backoff().delayForAttempt(job.attempts());
    Instant now = manager.clock().instant();
    boolean maxExReached = policy.maxExceptions() > 0 && nextExceptions >= policy.maxExceptions();
    boolean exhausted = maxExReached || isReleaseExhausted(now, policy, job, delay);
    if (exhausted) {
      failJob(run, error);
      return;
    }
    run.driver().release(job, delay, nextExceptions);
    LOG.atWarn()
        .setMessage("job failed and scheduled for retry")
        .addKeyValue("job", job.name())
        .addKeyValue("job_id", job.id())
        .addKeyValue("queue", job.queue())
        .addKeyValue("attempts", job.attempts())
        .addKeyValue("exceptions", nextExceptions)
        .addKeyValue("backoff_ms", delay.toMillis())
        .setCause(error)
        .log();
  }

  private static boolean isReleaseExhausted(
      Instant now, JobRegistration<?> reg, QueuedJob job, Duration delay) {
    Instant retryUntil = job.retryUntil();
    if (retryUntil != null) {
      return now.plus(delay).isAfter(retryUntil);
    }
    return job.attempts() >= reg.maxAttempts();
  }

  private static void failJob(JobRun run, Throwable error) {
    QueuedJob job = run.job();
    run.driver().fail(run.asFailed(), error);
    try {
      ScopedValue.where(JobContext.CURRENT, run.context())
          .call(
              () -> {
                run.registration().invokeFailed(run.payload(), error);
                return null;
              });
    } catch (Exception hookError) {
      LOG.atError()
          .setMessage("job failure handler threw")
          .addKeyValue("job", job.name())
          .addKeyValue("job_id", job.id())
          .setCause(hookError)
          .log();
    }
    LOG.atError()
        .setMessage("job permanently failed")
        .addKeyValue("job", job.name())
        .addKeyValue("job_id", job.id())
        .addKeyValue("queue", job.queue())
        .addKeyValue("attempts", job.attempts())
        .setCause(error)
        .log();
  }
}
