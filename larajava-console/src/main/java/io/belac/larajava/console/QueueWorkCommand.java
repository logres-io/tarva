package io.belac.larajava.console;

import io.belac.larajava.foundation.Application;
import io.belac.larajava.queue.QueueWorker;
import io.belac.larajava.queue.WorkerOptions;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import org.jspecify.annotations.Nullable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

/// Starts a queue worker consuming jobs in priority order (`queue:work`).
@Command(name = "queue:work", description = "Start processing jobs on the queue as a daemon.")
final class QueueWorkCommand implements Callable<Integer> {

  private final Application app;

  @Option(names = "--connection", description = "The queue connection to use.")
  @Nullable String connection;

  @Option(
      names = "--queue",
      description = "Comma-separated queue names in priority order.",
      defaultValue = "")
  String queue = "";

  @Option(
      names = "--sleep",
      description = "Seconds to sleep when no job is available.",
      defaultValue = "1")
  int sleepSeconds = 1;

  @Option(
      names = "--retry-after",
      description = "Visibility timeout in seconds before reclaiming stalled jobs.",
      defaultValue = "90")
  int retryAfterSeconds = 90;

  @Option(
      names = "--concurrency",
      description = "Number of concurrent virtual-thread workers.",
      defaultValue = "1")
  int concurrency = 1;

  @Option(
      names = "--max-jobs",
      description = "Maximum number of jobs to process before stopping (0 = unlimited).",
      defaultValue = "0")
  int maxJobs = 0;

  @Option(
      names = "--max-time",
      description = "Maximum seconds the worker should run (0 = unlimited).",
      defaultValue = "0")
  int maxTimeSeconds = 0;

  @Option(names = "--stop-when-empty", description = "Stop when all queues are empty.")
  boolean stopWhenEmpty;

  @Option(names = "--once", description = "Process at most one job and exit.")
  boolean once;

  QueueWorkCommand(Application app) {
    this.app = app;
  }

  @Override
  public Integer call() {
    List<String> queues = parseQueues(queue, app.config().string("queue.default", "default"));
    int effectiveMaxJobs = once ? 1 : maxJobs;
    boolean effectiveStopWhenEmpty = once || stopWhenEmpty;

    WorkerOptions opts =
        WorkerOptions.defaults()
            .withConnection(connection)
            .withQueues(queues)
            .withSleep(Duration.ofSeconds(Math.max(0, sleepSeconds)))
            .withRetryAfter(Duration.ofSeconds(Math.max(1, retryAfterSeconds)))
            .withConcurrency(Math.max(1, concurrency))
            .withMaxJobs(Math.max(0, effectiveMaxJobs))
            .withMaxTime(Duration.ofSeconds(Math.max(0, maxTimeSeconds)))
            .withStopWhenEmpty(effectiveStopWhenEmpty);

    QueueWorker.of(app, opts).run();
    return 0;
  }

  private static List<String> parseQueues(String raw, String fallback) {
    if (raw.isBlank()) {
      return List.of(fallback);
    }
    List<String> out = new ArrayList<>();
    for (String part : raw.split(",")) {
      String trimmed = part.strip();
      if (!trimmed.isEmpty()) {
        out.add(trimmed);
      }
    }
    return out.isEmpty() ? List.of(fallback) : out;
  }
}
