package io.belac.larajava.console;

import io.belac.larajava.queue.QueueDriver;
import io.belac.larajava.queue.QueueManager;
import java.io.PrintWriter;
import java.util.concurrent.Callable;
import org.jspecify.annotations.Nullable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;

/// Flushes all recorded failed jobs (`queue:flush`).
@Command(name = "queue:flush", description = "Flush all failed queue jobs.")
final class QueueFlushCommand implements Callable<Integer> {

  @Option(names = "--connection", description = "The queue connection to flush.")
  @Nullable String connection;

  @Spec
  @SuppressWarnings("NullAway.Init")
  CommandSpec spec;

  @Override
  public Integer call() {
    QueueManager manager = QueueManager.KEY.get();
    QueueDriver driver = connection == null ? manager.driver() : manager.driver(connection);
    long removed = driver.flushFailed();
    PrintWriter out = spec.commandLine().getOut();
    out.println("Flushed [" + removed + "] failed jobs.");
    out.flush();
    return 0;
  }
}
