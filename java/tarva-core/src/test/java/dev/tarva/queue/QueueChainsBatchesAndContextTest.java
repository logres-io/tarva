package dev.tarva.queue;

import static org.assertj.core.api.Assertions.assertThat;

import dev.tarva.config.Env;
import dev.tarva.context.Context;
import dev.tarva.foundation.Application;
import dev.tarva.telemetry.MemorySpanExporter;
import dev.tarva.telemetry.SpanData;
import dev.tarva.telemetry.SpanKind;
import dev.tarva.telemetry.TraceContext;
import dev.tarva.telemetry.Tracer;
import dev.tarva.testing.MutableClock;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

final class QueueChainsBatchesAndContextTest {

  @Test
  void chainRunsSequentiallyAndHaltsOnFailure() {
    List<String> executed = new CopyOnWriteArrayList<>();
    AtomicReference<Throwable> caught = new AtomicReference<>();

    try (Application app =
        Application.configure(
                Env.of(Map.of("APP_ENV", "testing", "QUEUE_CONNECTION", "memory")))
            .withServices(
                QueueManager.KEY,
                QueueManager.builder()
                    .<SendEmailJob>job(
                        SendEmailJob.class,
                        j -> j.tries(1).handle(job -> {
                          executed.add("email:" + job.email());
                          if ("boom@example.com".equals(job.email())) {
                            throw new IllegalStateException("smtp failed");
                          }
                        }))
                    .handle(AuditLogJob.class, job -> executed.add("audit:" + job.action()))
                    .boot())
            .build()) {
      app.run(
          () ->
              Queue.chain(
                      new SendEmailJob(1, "a@example.com"),
                      new AuditLogJob("sent-a"),
                      new SendEmailJob(2, "b@example.com"))
                  .dispatch());

      QueueWorker.of(app).drain();
      assertThat(executed).containsExactly("email:a@example.com", "audit:sent-a", "email:b@example.com");

      executed.clear();
      app.run(
          () ->
              Queue.chain(
                      new SendEmailJob(3, "boom@example.com"),
                      new AuditLogJob("should-not-run"))
                  .onFailure(caught::set)
                  .dispatch());

      QueueWorker.of(app).drain();
      assertThat(executed).containsExactly("email:boom@example.com");
      assertThat(caught.get()).isInstanceOf(IllegalStateException.class).hasMessage("smtp failed");
    }
  }

  @Test
  void batchTracksProgressRunsThenAndFinallyAndHandlesCancellation() {
    List<String> events = new CopyOnWriteArrayList<>();

    try (Application app =
        Application.configure(
                Env.of(Map.of("APP_ENV", "testing", "QUEUE_CONNECTION", "memory")))
            .withServices(
                QueueManager.KEY,
                QueueManager.builder()
                    .<SendEmailJob>job(
                        SendEmailJob.class,
                        j -> j.tries(1).handle(job -> {
                          events.add("run:" + job.email());
                          if ("bad@example.com".equals(job.email())) {
                            throw new IllegalStateException("bounced");
                          }
                        }))
                    .boot())
            .build()) {
      AtomicReference<String> batchId = new AtomicReference<>();
      app.run(
          () -> {
            Batch batch =
                Queue.batch(
                        new SendEmailJob(1, "one@example.com"),
                        new SendEmailJob(2, "two@example.com"))
                    .name("welcome-batch")
                    .progress(b -> events.add("progress:" + b.progress()))
                    .then(b -> events.add("then:" + b.name()))
                    .finallyDo(b -> events.add("finally:" + b.processedJobs()))
                    .dispatch();
            batchId.set(batch.id());
          });

      QueueWorker.of(app).drain();
      AtomicReference<Batch> finishedRef = new AtomicReference<>();
      app.run(() -> finishedRef.set(Queue.findBatch(batchId.get())));
      Batch finished = finishedRef.get();
      assertThat(finished).isNotNull();
      assertThat(finished.finished()).isTrue();
      assertThat(finished.progress()).isEqualTo(100);
      assertThat(finished.failedJobs()).isZero();
      assertThat(events)
          .contains("run:one@example.com", "run:two@example.com", "then:welcome-batch", "finally:2");

      // Failure without allowFailures cancels remaining jobs and skips then()
      events.clear();
      app.run(
          () -> {
            Batch b =
                Queue.batch(
                        new SendEmailJob(3, "bad@example.com"),
                        new SendEmailJob(4, "skipped@example.com"))
                    .then(batch -> events.add("then-should-not-fire"))
                    .onFailure((batch, err) -> events.add("failed:" + err.getMessage()))
                    .finallyDo(batch -> events.add("finally:cancelled=" + batch.cancelled()))
                    .dispatch();
            batchId.set(b.id());
          });

      QueueWorker.of(app).drain();
      AtomicReference<Batch> cancelledRef = new AtomicReference<>();
      app.run(() -> cancelledRef.set(Queue.findBatch(batchId.get())));
      Batch cancelled = cancelledRef.get();
      assertThat(cancelled).isNotNull();
      assertThat(cancelled.cancelled()).isTrue();
      assertThat(cancelled.failedJobs()).isEqualTo(1);
      assertThat(events)
          .containsExactly("run:bad@example.com", "failed:bounced", "finally:cancelled=true");
    }
  }

  @Test
  void propagatesVisibleAndHiddenContextIntoAsyncQueuedJobs() {
    AtomicReference<Object> seenVisible = new AtomicReference<>();
    AtomicReference<Object> seenHidden = new AtomicReference<>();

    try (Application app =
        Application.configure(
                Env.of(Map.of("APP_ENV", "testing", "QUEUE_CONNECTION", "memory")))
            .withServices(
                QueueManager.KEY,
                QueueManager.builder()
                    .handle(
                        AuditLogJob.class,
                        job -> {
                          seenVisible.set(Context.get("tenant_id"));
                          seenHidden.set(Context.getHidden("actor_secret"));
                        })
                    .boot())
            .build()) {
      app.run(
          () ->
              Context.scope(
                  () -> {
                    Context.add("tenant_id", "acme-42");
                    Context.addHidden("actor_secret", "internal-flag");
                    Queue.dispatch(new AuditLogJob("invoice.paid"));
                  }));

      assertThat(QueueWorker.of(app).drain()).isEqualTo(1);
      assertThat(seenVisible.get()).isEqualTo("acme-42");
      assertThat(seenHidden.get()).isEqualTo("internal-flag");
    }
  }

  @Test
  void propagatesOtelTraceContextThroughJobEnvelopeIntoAsyncAndSyncJobs() {
    MemorySpanExporter exporter = new MemorySpanExporter();
    AtomicReference<TraceContext> asyncTrace = new AtomicReference<>();
    AtomicReference<Object> asyncCtxTraceId = new AtomicReference<>();
    AtomicReference<Object> asyncCtxSpanId = new AtomicReference<>();
    AtomicReference<TraceContext> syncTrace = new AtomicReference<>();
    AtomicReference<Object> syncCtxTraceId = new AtomicReference<>();
    AtomicReference<Object> syncCtxSpanId = new AtomicReference<>();

    try (Application app =
        Application.configure(
                Env.of(Map.of("APP_ENV", "testing", "QUEUE_CONNECTION", "memory")))
            .withServices(
                Tracer.KEY, ctx -> new Tracer("queue-test", ctx.clock(), exporter))
            .withServices(
                QueueManager.KEY,
                QueueManager.builder()
                    .handle(
                        AuditLogJob.class,
                        job -> {
                          if ("async-trace".equals(job.action())) {
                            asyncTrace.set(Tracer.currentContext());
                            asyncCtxTraceId.set(Context.get("trace_id"));
                            asyncCtxSpanId.set(Context.get("span_id"));
                          } else {
                            syncTrace.set(Tracer.currentContext());
                            syncCtxTraceId.set(Context.get("trace_id"));
                            syncCtxSpanId.set(Context.get("span_id"));
                          }
                        })
                    .boot())
            .build()) {
      AtomicReference<TraceContext> parentCtx = new AtomicReference<>();
      AtomicReference<Object> outerCtxSpanAfterSync = new AtomicReference<>();
      app.run(
          () ->
              Context.scope(
                  () -> {
                    Tracer tracer = Tracer.KEY.get();
                    tracer.inSpan(
                        "http.checkout",
                        () -> {
                          TraceContext current = Tracer.currentContext();
                          parentCtx.set(current);
                          Context.add("trace_id", current.traceId());
                          Context.add("span_id", current.spanId());

                          Queue.dispatch(new AuditLogJob("async-trace"));
                          Queue.dispatchSync(new AuditLogJob("sync-trace"));
                          outerCtxSpanAfterSync.set(Context.get("span_id"));
                        });
                  }));

      assertThat(QueueWorker.of(app).drain()).isEqualTo(1);

      TraceContext parent = parentCtx.get();
      assertThat(parent).isNotNull();

      // Async job received child TraceContext and Context trace_id/span_id
      TraceContext asyncChild = asyncTrace.get();
      assertThat(asyncChild).isNotNull();
      assertThat(asyncChild.traceId()).isEqualTo(parent.traceId());
      assertThat(asyncChild.spanId()).isNotEqualTo(parent.spanId());
      assertThat(asyncCtxTraceId.get()).isEqualTo(parent.traceId());
      assertThat(asyncCtxSpanId.get()).isEqualTo(asyncChild.spanId());

      // Sync job received child TraceContext and did not clobber outer Context span_id
      TraceContext syncChild = syncTrace.get();
      assertThat(syncChild).isNotNull();
      assertThat(syncChild.traceId()).isEqualTo(parent.traceId());
      assertThat(syncChild.spanId()).isNotEqualTo(parent.spanId());
      assertThat(syncCtxTraceId.get()).isEqualTo(parent.traceId());
      assertThat(syncCtxSpanId.get()).isEqualTo(syncChild.spanId());
      assertThat(outerCtxSpanAfterSync.get()).isEqualTo(parent.spanId());

      // Both job spans exported as CONSUMER children of the dispatching span
      List<SpanData> consumerSpans =
          exporter.spans().stream().filter(s -> s.kind() == SpanKind.CONSUMER).toList();
      assertThat(consumerSpans).hasSize(2);
      assertThat(consumerSpans)
          .allSatisfy(
              s -> {
                assertThat(s.traceId()).isEqualTo(parent.traceId());
                assertThat(s.parentSpanId()).isEqualTo(parent.spanId());
              });
    }
  }

  @Test
  void jobEnvelopeDecodeRemainsBackwardCompatibleWithoutTraceparent() {
    String legacyJson = "{\"__tarva_ctx\":true,\"payload\":\"{\\\"action\\\":\\\"hi\\\"}\",\"visible\":{\"k\":\"v\"}}";
    JobEnvelope decoded = JobEnvelope.decode(legacyJson);
    assertThat(decoded.payloadJson()).isEqualTo("{\"action\":\"hi\"}");
    assertThat(decoded.visible()).containsEntry("k", "v");
    assertThat(decoded.hidden()).isEmpty();
    assertThat(decoded.traceparent()).isNull();

    JobEnvelope plain = JobEnvelope.decode("{\"action\":\"raw\"}");
    assertThat(plain.payloadJson()).isEqualTo("{\"action\":\"raw\"}");
    assertThat(plain.traceparent()).isNull();
  }

  @Test
  void jobsInChainsAndBatchesKeepTheirTriesBackoffAndQueue() {
    List<String> runs = new CopyOnWriteArrayList<>();
    MutableClock clock = new MutableClock(Instant.parse("2026-12-24T10:00:00Z"));
    try (Application app =
        Application.configure(Env.of(Map.of("APP_ENV", "testing", "QUEUE_CONNECTION", "memory")))
            .withClock(clock)
            .withServices(
                QueueManager.KEY,
                QueueManager.builder()
                    .<SendEmailJob>job(
                        SendEmailJob.class,
                        j ->
                            j.tries(2)
                                .backoff(Duration.ofSeconds(30))
                                .queue("mail")
                                .handle(
                                    job -> {
                                      runs.add(job.email());
                                      if (runs.size() == 1) {
                                        throw new IllegalStateException("try again");
                                      }
                                    }))
                    .handle(AuditLogJob.class, job -> runs.add(job.action()))
                    .boot())
            .build()) {
      QueueWorker worker =
          QueueWorker.of(app, WorkerOptions.defaults().withQueues("mail", "default"));

      app.run(() -> Queue.chain(new SendEmailJob(1, "a@b.c"), new AuditLogJob("sent")).dispatch());
      app.run(() -> assertThat(Queue.driver("memory").size("mail")).isEqualTo(1));
      assertThat(worker.drain()).isEqualTo(1);
      clock.advance(Duration.ofSeconds(30));
      worker.drain();
      assertThat(runs).containsExactly("a@b.c", "a@b.c", "sent");

      runs.clear();
      List<String> done = new CopyOnWriteArrayList<>();
      app.run(
          () ->
              Queue.batch(new SendEmailJob(2, "d@e.f"))
                  .then(batch -> done.add("then"))
                  .dispatch());
      assertThat(worker.drain()).isEqualTo(1);
      assertThat(done).isEmpty();
      clock.advance(Duration.ofSeconds(30));
      worker.drain();
      assertThat(runs).containsExactly("d@e.f", "d@e.f");
      assertThat(done).containsExactly("then");
    }
  }

  @Test
  void aFailedJobOfABatchCanBeRetriedOnItsOwn() {
    AtomicBoolean broken = new AtomicBoolean(true);
    List<String> runs = new CopyOnWriteArrayList<>();
    try (Application app =
        Application.configure(Env.of(Map.of("APP_ENV", "testing", "QUEUE_CONNECTION", "memory")))
            .withServices(
                QueueManager.KEY,
                QueueManager.builder()
                    .<SendEmailJob>job(
                        SendEmailJob.class,
                        j ->
                            j.tries(1)
                                .handle(
                                    job -> {
                                      if (broken.get()) {
                                        throw new IllegalStateException("down");
                                      }
                                      runs.add(job.email() + " " + Context.get("tenant"));
                                    }))
                    .boot())
            .build()) {
      app.run(
          () ->
              Context.scope(
                  () -> {
                    Context.add("tenant", "acme");
                    Queue.batch(new SendEmailJob(1, "a@b.c")).dispatch();
                  }));
      QueueWorker.of(app).drain();
      broken.set(false);
      app.run(
          () -> {
            QueueDriver driver = Queue.driver("memory");
            assertThat(driver.failedJobs()).hasSize(1);
            assertThat(driver.failedJobs().getFirst().name()).doesNotContain("batch");
            driver.retryFailed(driver.failedJobs().getFirst().uuid());
          });
      QueueWorker.of(app).drain();
      assertThat(runs).containsExactly("a@b.c acme");
    }
  }

  @Test
  void aJobThatStopsItsWorkerIsNotRunMoreOftenThanItsTries() {
    MutableClock clock = new MutableClock(Instant.parse("2026-12-24T10:00:00Z"));
    AtomicInteger runs = new AtomicInteger();
    try (Application app =
        Application.configure(Env.of(Map.of("APP_ENV", "testing", "QUEUE_CONNECTION", "memory")))
            .withClock(clock)
            .withServices(
                QueueManager.KEY,
                QueueManager.builder()
                    .<AuditLogJob>job(
                        AuditLogJob.class, j -> j.tries(2).handle(job -> runs.incrementAndGet()))
                    .boot())
            .build()) {
      app.run(
          () -> {
            Queue.dispatch(new AuditLogJob("crash"));
            // Two workers claimed the job and stopped before they finished it.
            assertThat(Queue.driver("memory").pop("default", Duration.ofSeconds(90))).isNotNull();
            clock.advance(Duration.ofSeconds(91));
            assertThat(Queue.driver("memory").pop("default", Duration.ofSeconds(90))).isNotNull();
            clock.advance(Duration.ofSeconds(91));
          });
      QueueWorker.of(app).drain();
      assertThat(runs).hasValue(0);
      app.run(
          () ->
              assertThat(Queue.driver("memory").failedJobs().getFirst().exception())
                  .contains("attempted too many times (2)"));
    }
  }

  @Test
  void aWorkerOutlivesErrorsOfJobsAndOfTheQueue() throws Exception {
    AtomicInteger polls = new AtomicInteger();
    CountDownLatch done = new CountDownLatch(1);
    MemoryQueueDriver memory = new MemoryQueueDriver(InstantSource.system());
    QueueDriver flaky =
        (QueueDriver)
            Proxy.newProxyInstance(
                QueueDriver.class.getClassLoader(),
                new Class<?>[] {QueueDriver.class},
                (proxy, method, args) -> {
                  if (method.getName().equals("pop") && polls.incrementAndGet() == 1) {
                    throw new IllegalStateException("connection lost");
                  }
                  return method.invoke(memory, args);
                });
    try (Application app =
        Application.configure(Env.of(Map.of("APP_ENV", "testing", "QUEUE_CONNECTION", "flaky")))
            .withServices(
                QueueManager.KEY,
                QueueManager.builder()
                    .driver("flaky", ctx -> flaky)
                    .<SendEmailJob>job(
                        SendEmailJob.class,
                        j ->
                            j.tries(1)
                                .handle(
                                    job -> {
                                      throw new StackOverflowError();
                                    }))
                    .handle(AuditLogJob.class, job -> done.countDown())
                    .boot())
            .build()) {
      app.run(
          () -> {
            Queue.dispatch(new SendEmailJob(1, "a@b.c"));
            Queue.dispatch(new AuditLogJob("after"));
          });
      QueueWorker worker =
          QueueWorker.of(app, WorkerOptions.defaults().withSleep(Duration.ofMillis(5)));
      Thread thread = Thread.ofVirtual().start(worker::run);
      assertThat(done.await(10, TimeUnit.SECONDS)).isTrue();
      worker.stop();
      thread.join();
      assertThat(memory.failedJobs()).hasSize(1);
    }
  }
}
