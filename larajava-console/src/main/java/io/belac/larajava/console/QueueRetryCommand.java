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
import picocli.CommandLine.Parameters;
import picocli.CommandLine.Spec;

/// Re-enqueues one or all failed jobs (`queue:retry <uuid|all>`).
@Command(name = "queue:retry", description = "Retry a failed queue job by UUID, or 'all'.")
final class QueueRetryCommand implements Callable<Integer> {

  @Parameters(index = "0", description = "Failed job UUID, or 'all'.")
  String id = "";

  @Option(names = "--connection", description = "The queue connection to use.")
  @Nullable String connection;

  @Spec
  @SuppressWarnings("NullAway.Init")
  CommandSpec spec;

  @Override
  public Integer call() {
    QueueManager manager = QueueManager.KEY.get();
    QueueDriver driver = connection == null ? manager.driver() : manager.driver(connection);
    PrintWriter out = spec.commandLine().getOut();
    if ("all".equalsIgnoreCase(id)) {
      List<FailedJob> failed = driver.failedJobs();
      int count = 0;
      for (FailedJob job : failed) {
        if (driver.retryFailed(job.uuid())) {
          count++;
        }
      }
      out.println("Pushed [" + count + "] failed jobs back onto the queue.");
      out.flush();
      return 0;
    }
    if (!driver.retryFailed(id)) {
      spec.commandLine().getErr().println("Failed job [" + id + "] not found.");
      spec.commandLine().getErr().flush();
      return 1;
    }
    out.println("The failed job [" + id + "] has been pushed back onto the queue.");
    out.flush();
    return 0;
  }
}
