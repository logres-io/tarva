package io.belac.larajava.database.migrations;

import io.belac.larajava.database.seeding.DatabaseSeeders;
import io.belac.larajava.database.seeding.Seeder;
import java.io.PrintWriter;
import java.util.concurrent.Callable;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;

/// Runs the application's database seeder (`db:seed [--class=<name>] [--force]`).
@Command(name = "db:seed", description = "Seed the database with records.")
final class DbSeedCommand implements Callable<Integer> {

  private final Supplier<DatabaseSeeders> seeders;

  @Spec
  @SuppressWarnings("NullAway.Init")
  CommandSpec spec;

  @Option(names = "--class", description = "Name of a specific seeder class to run.")
  @Nullable String seederClass;

  @Option(names = "--force", description = "Run in production.")
  boolean force;

  DbSeedCommand(Supplier<DatabaseSeeders> seeders) {
    this.seeders = seeders;
  }

  @Override
  public Integer call() {
    PrintWriter out = spec.commandLine().getOut();
    PrintWriter err = spec.commandLine().getErr();
    if (ProductionGuard.refuses(force, "db:seed", err)) {
      return 1;
    }
    try {
      DatabaseSeeders registry = seeders.get();
      Seeder target = seederClass == null || seederClass.isBlank()
          ? registry.defaultSeeder()
          : registry.find(seederClass.strip());
      if (target == null) {
        err.println(seederClass == null
            ? "No default seeder is registered."
            : "Unknown seeder '" + seederClass + "'. Available: " + registry.names());
        err.flush();
        return 1;
      }
      target.run();
      out.println("Seeded: " + target.name());
      out.flush();
      return 0;
    } catch (Exception e) {
      err.println("Seeding failed: " + e.getMessage());
      err.flush();
      return 1;
    }
  }
}
