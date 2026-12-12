package io.belac.larajava.console;

import io.belac.larajava.foundation.Application;
import io.belac.larajava.schedule.Schedule;
import io.belac.larajava.schedule.ScheduledTask;
import java.io.PrintWriter;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Spec;

/// Lists all registered scheduled tasks, their cron expressions, next due time, and options.
@Command(name = "schedule:list", description = "List all scheduled tasks.")
final class ScheduleListCommand implements Callable<Integer> {

  private final Application app;

  @Spec
  @SuppressWarnings("NullAway.Init")
  CommandSpec spec;

  ScheduleListCommand(Application app) {
    this.app = app;
  }

  @Override
  public Integer call() {
    Schedule schedule = Schedule.KEY.get();
    List<ScheduledTask> tasks = schedule.tasks();
    PrintWriter out = spec.commandLine().getOut();
    if (tasks.isEmpty()) {
      out.println("No scheduled tasks have been defined.");
      out.flush();
      return 0;
    }

    Instant now = app.clock().instant();
    List<String[]> rows = new ArrayList<>(tasks.size() + 1);
    rows.add(new String[] {"CRON", "NAME", "NEXT DUE", "OPTIONS"});
    for (ScheduledTask task : tasks) {
      List<String> opts = new ArrayList<>();
      if (task.isWithoutOverlapping()) {
        opts.add("withoutOverlapping");
      }
      if (task.isOnOneServer()) {
        opts.add("onOneServer");
      }
      if (task.isRunInBackground()) {
        opts.add("background");
      }
      rows.add(new String[] {
        task.expression(),
        task.name(),
        task.nextRunAfter(now).toOffsetDateTime().toString(),
        String.join(", ", opts)
      });
    }

    int[] widths = new int[4];
    for (String[] row : rows) {
      for (int i = 0; i < 4; i++) {
        widths[i] = Math.max(widths[i], row[i].length());
      }
    }
    for (String[] row : rows) {
      StringBuilder line = new StringBuilder();
      for (int i = 0; i < 4; i++) {
        line.append(row[i]).append(" ".repeat(widths[i] - row[i].length() + 2));
      }
      out.println(line.toString().stripTrailing());
    }
    out.println();
    out.println("Showing [" + tasks.size() + "] scheduled tasks");
    out.flush();
    return 0;
  }
}
