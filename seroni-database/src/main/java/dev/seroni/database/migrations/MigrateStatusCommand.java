package dev.seroni.database.migrations;

import dev.seroni.database.DB;
import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;

/// Lists every migration with its batch and state.
@Command(name = "migrate:status", description = "Show the status of each migration.")
final class MigrateStatusCommand implements Callable<Integer> {

  private final Supplier<List<Migration>> migrations;

  @Spec
  @SuppressWarnings("NullAway.Init")
  CommandSpec spec;

  @Option(names = "--database", description = "Named database connection to inspect.")
  @Nullable String database;

  MigrateStatusCommand(Supplier<List<Migration>> migrations) {
    this.migrations = migrations;
  }

  @Override
  public Integer call() {
    PrintWriter out = spec.commandLine().getOut();
    PrintWriter err = spec.commandLine().getErr();
    List<MigrationStatus> statuses;
    try {
      var conn = database != null && !database.isBlank() ? DB.connection(database) : DB.connection();
      statuses = new Migrator(conn, migrations.get()).status();
    } catch (RuntimeException e) {
      err.println("Cannot read the migration status: " + e.getMessage());
      err.flush();
      return 1;
    }
    List<String[]> rows = new ArrayList<>();
    rows.add(new String[] {"MIGRATION", "BATCH", "STATUS"});
    for (MigrationStatus s : statuses) {
      rows.add(new String[] {
        s.migration(), s.batch() == null ? "" : String.valueOf(s.batch()), s.state().label()});
    }
    int width = rows.stream().mapToInt(r -> r[0].length()).max().orElse(0);
    for (String[] row : rows) {
      out.println((row[0] + " ".repeat(width - row[0].length() + 2) + row[1]
          + " ".repeat(Math.max(0, 7 - row[1].length())) + row[2]).stripTrailing());
    }
    out.flush();
    return 0;
  }
}
