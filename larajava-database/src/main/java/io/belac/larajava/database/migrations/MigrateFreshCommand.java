package io.belac.larajava.database.migrations;

import io.belac.larajava.database.DB;
import java.io.PrintWriter;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.function.Supplier;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;

/// Drops every table, then runs all migrations.
@Command(name = "migrate:fresh", description = "Drop all tables and run all migrations.")
final class MigrateFreshCommand implements Callable<Integer> {

  private final Supplier<List<Migration>> migrations;

  @Spec
  @SuppressWarnings("NullAway.Init")
  CommandSpec spec;

  @Option(names = "--force", description = "Run in production.")
  boolean force;

  MigrateFreshCommand(Supplier<List<Migration>> migrations) {
    this.migrations = migrations;
  }

  @Override
  public Integer call() {
    PrintWriter out = spec.commandLine().getOut();
    PrintWriter err = spec.commandLine().getErr();
    if (ProductionGuard.refuses(force, "migrate:fresh", err)) {
      return 1;
    }
    try {
      List<String> ran = new Migrator(DB.connection(), migrations.get()).fresh();
      out.println("Dropped all tables.");
      ran.forEach(name -> out.println("Migrated: " + name));
      out.flush();
      return 0;
    } catch (Exception e) {
      err.println("Migration failed: " + e.getMessage());
      err.flush();
      return 1;
    }
  }
}
