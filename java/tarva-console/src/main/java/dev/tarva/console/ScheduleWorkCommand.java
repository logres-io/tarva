package dev.tarva.console;

import dev.tarva.foundation.Application;
import dev.tarva.schedule.ScheduleRunResult;
import dev.tarva.schedule.ScheduleWorker;
import java.io.PrintWriter;
import java.util.concurrent.Callable;
import org.jspecify.annotations.Nullable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;

/// Runs the scheduler continuously on every minute boundary until interrupted (`schedule:work`).
///
/// A thin wrapper over [ScheduleWorker]: the loop never waits for a tick, each minute's tasks
/// start on their own virtual threads, so a slow task can never make it miss a minute. A task
/// that outlasts its interval therefore runs again alongside itself; use `withoutOverlapping()`
/// on tasks that must not. On exit the command waits for ticks still in flight.
@Command(name = "schedule:work", description = "Start the schedule worker.")
final class ScheduleWorkCommand implements Callable<Integer> {

  private final Application app;

  @Option(
      names = "--max-ticks",
      description = "Maximum number of minute ticks to run (0 = unlimited).",
      defaultValue = "0")
  int maxTicks;

  @Option(
      names = "--lock",
      description = "Run each minute on one instance only, claimed through the cache.")
  boolean lock;

  @Option(
      names = "--lock-store",
      description = "Cache store that claims each minute (implies --lock; default store if unset).")
  @Nullable String lockStore;

  @Spec
  @SuppressWarnings("NullAway.Init")
  CommandSpec spec;

  ScheduleWorkCommand(Application app) {
    this.app = app;
  }

  @Override
  public Integer call() {
    PrintWriter out = spec.commandLine().getOut();
    out.println("Running scheduled tasks every minute...");
    out.flush();

    ScheduleWorker worker = ScheduleWorker.of(app).maxTicks(maxTicks).onTick(r -> report(out, r));
    String store = lockStore;
    if (store != null) {
      worker.lockAcrossInstances(store);
    } else if (lock) {
      worker.lockAcrossInstances();
    }
    worker.run();
    return 0;
  }

  private static void report(PrintWriter out, ScheduleRunResult result) {
    synchronized (out) {
      out.println(
          "[" + result.evaluatedAt() + "] ran=" + result.ranCount()
              + " failed=" + result.failedCount());
      out.flush();
    }
  }
}
