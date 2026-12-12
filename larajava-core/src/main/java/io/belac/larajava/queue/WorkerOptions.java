package io.belac.larajava.queue;

import io.belac.larajava.ValueBased;
import java.time.Duration;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// Configuration for [QueueWorker].
@ValueBased
public record WorkerOptions(
    @Nullable String connection,
    List<String> queues,
    Duration sleep,
    Duration retryAfter,
    int concurrency,
    int maxJobs,
    Duration maxTime,
    boolean stopWhenEmpty) {

  public WorkerOptions {
    queues = List.copyOf(queues);
    if (queues.isEmpty()) {
      throw new IllegalArgumentException("worker must listen to at least one queue");
    }
    if (sleep.isNegative()) {
      throw new IllegalArgumentException("sleep must not be negative");
    }
    if (retryAfter.isZero() || retryAfter.isNegative()) {
      throw new IllegalArgumentException("retryAfter must be positive");
    }
    if (concurrency < 1) {
      throw new IllegalArgumentException("concurrency must be at least 1");
    }
    if (maxJobs < 0) {
      throw new IllegalArgumentException("maxJobs must not be negative");
    }
    if (maxTime.isNegative()) {
      throw new IllegalArgumentException("maxTime must not be negative");
    }
  }

  public static WorkerOptions defaults() {
    return new WorkerOptions(
        null,
        List.of("default"),
        Duration.ofSeconds(1),
        Duration.ofSeconds(90),
        1,
        0,
        Duration.ZERO,
        false);
  }

  public WorkerOptions withConnection(@Nullable String connection) {
    return new WorkerOptions(
        connection, queues, sleep, retryAfter, concurrency, maxJobs, maxTime, stopWhenEmpty);
  }

  public WorkerOptions withQueues(String... queues) {
    return new WorkerOptions(
        connection,
        List.of(queues),
        sleep,
        retryAfter,
        concurrency,
        maxJobs,
        maxTime,
        stopWhenEmpty);
  }

  public WorkerOptions withQueues(List<String> queues) {
    return new WorkerOptions(
        connection, queues, sleep, retryAfter, concurrency, maxJobs, maxTime, stopWhenEmpty);
  }

  public WorkerOptions withSleep(Duration sleep) {
    return new WorkerOptions(
        connection, queues, sleep, retryAfter, concurrency, maxJobs, maxTime, stopWhenEmpty);
  }

  public WorkerOptions withRetryAfter(Duration retryAfter) {
    return new WorkerOptions(
        connection, queues, sleep, retryAfter, concurrency, maxJobs, maxTime, stopWhenEmpty);
  }

  public WorkerOptions withConcurrency(int concurrency) {
    return new WorkerOptions(
        connection, queues, sleep, retryAfter, concurrency, maxJobs, maxTime, stopWhenEmpty);
  }

  public WorkerOptions withMaxJobs(int maxJobs) {
    return new WorkerOptions(
        connection, queues, sleep, retryAfter, concurrency, maxJobs, maxTime, stopWhenEmpty);
  }

  public WorkerOptions withMaxTime(Duration maxTime) {
    return new WorkerOptions(
        connection, queues, sleep, retryAfter, concurrency, maxJobs, maxTime, stopWhenEmpty);
  }

  public WorkerOptions withStopWhenEmpty(boolean stopWhenEmpty) {
    return new WorkerOptions(
        connection, queues, sleep, retryAfter, concurrency, maxJobs, maxTime, stopWhenEmpty);
  }
}
