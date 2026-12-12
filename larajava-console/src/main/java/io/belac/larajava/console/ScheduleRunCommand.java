package io.belac.larajava.console;

import io.belac.larajava.schedule.Schedule;
import io.belac.larajava.schedule.ScheduleRunResult;
import io.belac.larajava.schedule.ScheduleTaskOutcome;
import io.belac.larajava.schedule.ScheduleTaskStatus;
import java.io.PrintWriter;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Spec;

/// Evaluates and executes all scheduled tasks due at the current minute (`schedule:run`).
@Command(name = "schedule:run", description = "Run the scheduled commands that are due.")
final class ScheduleRunCommand implements Callable<Integer> {

  @Spec
  @SuppressWarnings("NullAway.Init")
  CommandSpec spec;

  @Override
  public Integer call() {
    Schedule schedule = Schedule.KEY.get();
    ScheduleRunResult result = schedule.runDue();
    PrintWriter out = spec.commandLine().getOut();

    if (result.dueCount() == 0) {
      out.println("No scheduled commands are ready to run.");
      out.flush();
      return 0;
    }

    for (ScheduleTaskOutcome outcome : result.outcomes()) {
      if (outcome.status() == ScheduleTaskStatus.SKIPPED_NOT_DUE) {
        continue;
      }
      String status = formatStatus(outcome.status());
      long ms = outcome.duration().toMillis();
      out.println(outcome.name() + "  " + ms + "ms  " + status);
      if (outcome.error() != null) {
        out.println("  " + outcome.error().getClass().getSimpleName() + ": " + outcome.error().getMessage());
      }
    }
    out.flush();
    return result.hasFailures() ? 1 : 0;
  }

  private static String formatStatus(ScheduleTaskStatus status) {
    return switch (status) {
      case RAN -> "DONE";
      case RUNNING_IN_BACKGROUND -> "RUNNING (background)";
      case SKIPPED_FILTER -> "SKIPPED (filter)";
      case SKIPPED_OVERLAP -> "SKIPPED (overlapping)";
      case SKIPPED_OTHER_SERVER -> "SKIPPED (other server)";
      case FAILED -> "FAIL";
      case SKIPPED_NOT_DUE -> "NOT DUE";
    };
  }
}
