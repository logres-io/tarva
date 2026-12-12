package io.belac.larajava.console;

import io.belac.larajava.queue.FailedJob;
import io.belac.larajava.queue.QueueDriver;
import io.belac.larajava.queue.QueueManager;
import java.io.PrintWriter;
import java.util.List;
import java.util.concurrent.Callable;
import org.jspecify.annotations.Nullable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;

/// Lists permanently failed jobs recorded on a queue connection (`queue:failed`).
@Command(name = "queue:failed", description = "List all failed queue jobs.")
final class QueueFailedCommand implements Callable<Integer> {

  @Option(names = "--connection", description = "The queue connection to inspect.")
  @Nullable String connection;

  @Spec
  @SuppressWarnings("NullAway.Init")
  CommandSpec spec;

  @Override
  public Integer call() {
    QueueManager manager = QueueManager.KEY.get();
    QueueDriver driver = connection == null ? manager.driver() : manager.driver(connection);
    List<FailedJob> failed = driver.failedJobs();
    PrintWriter out = spec.commandLine().getOut();
    if (failed.isEmpty()) {
      out.println("No failed jobs found.");
      out.flush();
      return 0;
    }
    for (FailedJob job : failed) {
      out.println(job.uuid() + "  " + job.connection() + ":" + job.queue() + "  " + job.name() + "  " + job.failedAt());
    }
    out.flush();
    return 0;
  }
}
