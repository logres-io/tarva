package io.belac.larajava.console;

import io.belac.larajava.foundation.Application;
import io.belac.larajava.schedule.Schedule;
import io.belac.larajava.schedule.ScheduleRunResult;
import java.io.PrintWriter;
import java.time.Instant;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;

/// Runs the scheduler continuously on every minute boundary until interrupted (`schedule:work`).
@Command(name = "schedule:work", description = "Start the schedule worker.")
final class ScheduleWorkCommand implements Callable<Integer> {

  private final Application app;

  @Option(
      names = "--max-ticks",
      description = "Maximum number of minute ticks to run (0 = unlimited).",
      defaultValue = "0")
  int maxTicks;

  @Spec
  @SuppressWarnings("NullAway.Init")
  CommandSpec spec;

  ScheduleWorkCommand(Application app) {
    this.app = app;
  }

  @Override
  public Integer call() {
    Schedule schedule = Schedule.KEY.get();
    PrintWriter out = spec.commandLine().getOut();
    out.println("Running scheduled tasks every minute...");
    out.flush();

    long lastMinute = -1L;
    int ticks = 0;
    while (!Thread.currentThread().isInterrupted()) {
      Instant now = app.clock().instant();
      long currentMinute = now.getEpochSecond() / 60L;
      if (currentMinute != lastMinute) {
        lastMinute = currentMinute;
        ScheduleRunResult result = schedule.runDue(now);
        out.println("[" + now + "] ran=" + result.ranCount() + " failed=" + result.failedCount());
        out.flush();
        ticks++;
        if (maxTicks > 0 && ticks >= maxTicks) {
          return 0;
        }
      }
      try {
        Thread.sleep(500L);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        break;
      }
    }
    return 0;
  }
}
