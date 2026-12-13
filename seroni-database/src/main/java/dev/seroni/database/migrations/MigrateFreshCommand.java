package dev.seroni.database.migrations;

import dev.seroni.database.DB;
import dev.seroni.database.seeding.DatabaseSeeders;
import dev.seroni.database.seeding.Seeder;
import java.io.PrintWriter;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;

/// Drops every table, then runs all migrations.
@Command(name = "migrate:fresh", description = "Drop all tables and run all migrations.")
final class MigrateFreshCommand implements Callable<Integer> {

  private final Supplier<List<Migration>> migrations;
  private final @Nullable Supplier<DatabaseSeeders> seeders;

  @Spec
  @SuppressWarnings("NullAway.Init")
  CommandSpec spec;

  @Option(names = "--force", description = "Run in production.")
  boolean force;

  @Option(names = "--seed", description = "Run the default database seeder after migrating.")
  boolean seed;

  @Option(names = "--database", description = "Named database connection to reset and migrate.")
  @Nullable String database;

  MigrateFreshCommand(Supplier<List<Migration>> migrations) {
    this(migrations, null);
  }

  MigrateFreshCommand(
      Supplier<List<Migration>> migrations,
      @Nullable Supplier<DatabaseSeeders> seeders) {
    this.migrations = migrations;
    this.seeders = seeders;
  }

  @Override
  public Integer call() {
    PrintWriter out = spec.commandLine().getOut();
    PrintWriter err = spec.commandLine().getErr();
    if (ProductionGuard.refuses(force, "migrate:fresh", err)) {
      return 1;
    }
    try {
      var conn = database != null && !database.isBlank() ? DB.connection(database) : DB.connection();
      List<String> ran = new Migrator(conn, migrations.get()).fresh();
      out.println("Dropped all tables.");
      ran.forEach(name -> out.println("Migrated: " + name));
      if (seed) {
        if (seeders == null || seeders.get().defaultSeeder() == null) {
          err.println("No default seeder is registered for --seed.");
          err.flush();
          return 1;
        }
        Seeder s = seeders.get().defaultSeeder();
        s.run();
        out.println("Seeded: " + s.name());
      }
      out.flush();
      return 0;
    } catch (Exception e) {
      err.println("Migration failed: " + e.getMessage());
      err.flush();
      return 1;
    }
  }
}
