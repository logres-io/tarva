package io.belac.larajava.queue;

import static org.assertj.core.api.Assertions.assertThat;

import io.belac.larajava.config.Env;
import io.belac.larajava.context.Context;
import io.belac.larajava.foundation.Application;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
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
                    .handle(
                        SendEmailJob.class,
                        job -> {
                          executed.add("email:" + job.email());
                          if ("boom@example.com".equals(job.email())) {
                            throw new IllegalStateException("smtp failed");
                          }
                        })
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
                    .handle(
                        SendEmailJob.class,
                        job -> {
                          events.add("run:" + job.email());
                          if ("bad@example.com".equals(job.email())) {
                            throw new IllegalStateException("bounced");
                          }
                        })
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
}
