package dev.seroni.redis;

import static org.assertj.core.api.Assertions.assertThat;

import dev.seroni.config.Env;
import dev.seroni.foundation.Application;
import dev.seroni.queue.FailedJob;
import dev.seroni.queue.JobContext;
import dev.seroni.queue.Queue;
import dev.seroni.queue.QueueDriver;
import dev.seroni.queue.QueueManager;
import dev.seroni.queue.QueueWorker;
import dev.seroni.queue.QueuedJob;
import dev.seroni.queue.WorkerOptions;
import dev.seroni.rate.Limit;
import dev.seroni.rate.RateLimit;
import dev.seroni.testing.MutableClock;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RedisQueueTest {

  @TempDir
  Path tempDir;

  @Test
  void redisQueueDriverHandlesDelayedJobsRetriesBackoffFailedJobsAndStallReclamation()
      throws Exception {
    MutableClock clock = new MutableClock(Instant.parse("2026-12-12T10:00:00Z"));
    AtomicInteger attempts = new AtomicInteger();
    List<String> failedHooks = new ArrayList<>();
    boolean[] shouldFail = new boolean[] {true};

    try (EphemeralRedis redis = EphemeralRedis.start(tempDir.resolve("redis-queue"))) {
      Application app = Application.configure(Env.of(Map.of(
              "REDIS_URL", redis.url(),
              "QUEUE_CONNECTION", "redis")))
          .withClock(clock)
          .withServices(RedisClient.KEY, RedisClient::boot)
          .withServices(
              QueueManager.KEY,
              QueueManager.builder()
                  .driver("redis", RedisQueue::driver)
                  .job(RedisEmailJob.class, job -> job
                      .name("mail.redis_welcome")
                      .tries(3)
                      .backoff(Duration.ofSeconds(10), Duration.ofSeconds(30))
                      .handle(p -> {
                        attempts.incrementAndGet();
                        if (shouldFail[0]) {
                          throw new IllegalStateException("smtp unreachable");
                        }
                      })
                      .failed((p, err) -> failedHooks.add(p.email() + ":" + err.getMessage())))
                  .boot())
          .build();

      try (app) {
        app.run(() -> Queue.dispatchAfter(
            Duration.ofSeconds(5), new RedisEmailJob(7, "bob@example.com")));
        app.run(() -> assertThat(Queue.size("default")).isEqualTo(1));

        QueueWorker worker = QueueWorker.of(app);
        // Delayed 5s -> not ready yet
        assertThat(worker.processNext()).isFalse();
        clock.advance(Duration.ofSeconds(5));

        // Attempt 1 fails -> backoff 10s
        assertThat(worker.processNext()).isTrue();
        assertThat(attempts.get()).isEqualTo(1);
        clock.advance(Duration.ofSeconds(9));
        assertThat(worker.processNext()).isFalse();

        // Attempt 2 fails -> backoff 30s
        clock.advance(Duration.ofSeconds(1));
        assertThat(worker.processNext()).isTrue();
        assertThat(attempts.get()).isEqualTo(2);
        clock.advance(Duration.ofSeconds(29));
        assertThat(worker.processNext()).isFalse();

        // Attempt 3 fails -> moved to failed store
        clock.advance(Duration.ofSeconds(1));
        assertThat(worker.processNext()).isTrue();
        assertThat(attempts.get()).isEqualTo(3);
        assertThat(failedHooks).containsExactly("bob@example.com:smtp unreachable");

        List<FailedJob> failed = new ArrayList<>();
        app.run(() -> {
          assertThat(Queue.size("default")).isZero();
          failed.addAll(Queue.driver().failedJobs());
        });
        assertThat(failed).hasSize(1);
        FailedJob record = failed.getFirst();
        assertThat(record.connection()).isEqualTo("redis");
        assertThat(record.name()).isEqualTo("mail.redis_welcome");

        // Retry from failed store
        shouldFail[0] = false;
        app.run(() -> {
          assertThat(Queue.driver().findFailed(record.uuid())).isNotNull();
          assertThat(Queue.driver().retryFailed(record.uuid())).isTrue();
          assertThat(Queue.driver().failedJobs()).isEmpty();
        });
        assertThat(worker.processNext()).isTrue();
        assertThat(attempts.get()).isEqualTo(4);
        app.run(() -> assertThat(Queue.size("default")).isZero());

        // Stalled reserved job reclamation after visibility timeout
        app.run(() -> {
          QueueDriver d = Queue.driver();
          d.push("stalled", "mail.redis_welcome", "{\"user_id\":9,\"email\":\"x@y.z\"}", clock.instant(), null);
          QueuedJob first = d.pop("stalled", Duration.ofSeconds(45));
          assertThat(first).isNotNull();
          assertThat(first.attempts()).isEqualTo(1);
          assertThat(d.pop("stalled", Duration.ofSeconds(45))).isNull();

          clock.advance(Duration.ofSeconds(45));
          QueuedJob reclaimed = d.pop("stalled", Duration.ofSeconds(45));
          assertThat(reclaimed).isNotNull();
          assertThat(reclaimed.attempts()).isEqualTo(2);

          // Lease fencing: stale Worker A cannot delete, release, or fail Worker B's live job
          d.delete(first);
          d.release(first, Duration.ZERO, 1);
          d.fail(first, new IllegalStateException("stale worker failure"));
          assertThat(d.size("stalled")).isEqualTo(1);
          assertThat(d.failedJobs()).isEmpty();
          assertThat(d.pop("stalled", Duration.ofSeconds(45))).isNull();

          d.delete(reclaimed);
          assertThat(d.size("stalled")).isZero();

          // Bounded migration: 125 due delayed jobs migrate cleanly without dropping any
          Instant dueAt = clock.instant().plusSeconds(10);
          for (int i = 0; i < 125; i++) {
            d.push("burst", "mail.redis_welcome", "{\"user_id\":" + i + ",\"email\":\"b@c.d\"}", dueAt, null);
          }
          clock.advance(Duration.ofSeconds(10));
          int popped = 0;
          QueuedJob j;
          while ((j = d.pop("burst", Duration.ofSeconds(30))) != null) {
            d.delete(j);
            popped++;
          }
          assertThat(popped).isEqualTo(125);
          assertThat(d.size("burst")).isZero();
        });
      }
    }
  }

  @Test
  void redisQueueDriverSupportsPriorityQueuesAndTooManyAttemptsRelease() throws Exception {
    MutableClock clock = new MutableClock(Instant.parse("2026-12-12T10:00:00Z"));
    List<String> log = new ArrayList<>();

    try (EphemeralRedis redis = EphemeralRedis.start(tempDir.resolve("redis-throttle"))) {
      Application app = Application.configure(Env.of(Map.of(
              "REDIS_URL", redis.url(),
              "QUEUE_CONNECTION", "redis")))
          .withClock(clock)
          .withServices(RedisClient.KEY, RedisClient::boot)
          .withServices(
              QueueManager.KEY,
              QueueManager.builder()
                  .driver("redis", RedisQueue::driver)
                  .job(RedisEmailJob.class, job -> job
                      .tries(4)
                      .maxExceptions(1)
                      .backoff(Duration.ofMinutes(5))
                      .handle(p -> {
                        RateLimit.attempt("redis-mail", Limit.per(1, Duration.ofSeconds(15)));
                        log.add(p.email() + ":q=" + JobContext.current().queue()
                            + ":a=" + JobContext.current().attempts());
                      }))
                  .boot())
          .build();

      try (app) {
        app.run(() -> {
          Queue.of(new RedisEmailJob(1, "low@example.com")).onQueue("low").dispatch();
          Queue.of(new RedisEmailJob(2, "high@example.com")).onQueue("high").dispatch();
        });

        QueueWorker worker = QueueWorker.of(
            app, WorkerOptions.defaults().withQueues("high", "low"));
        // High runs first and consumes the rate limit; low hits TooManyAttemptsException -> released 15s
        assertThat(worker.drain()).isEqualTo(2);
        assertThat(log).containsExactly("high@example.com:q=high:a=1");

        clock.advance(Duration.ofSeconds(14));
        assertThat(worker.processNext()).isFalse();

        clock.advance(Duration.ofSeconds(1));
        assertThat(worker.processNext()).isTrue();
        assertThat(log).containsExactly(
            "high@example.com:q=high:a=1",
            "low@example.com:q=low:a=2");
        app.run(() -> assertThat(Queue.driver().failedJobs()).isEmpty());
      }
    }
  }
}
