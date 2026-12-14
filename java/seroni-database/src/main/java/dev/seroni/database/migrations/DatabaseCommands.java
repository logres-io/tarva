package dev.seroni.database.migrations;

import dev.seroni.console.Console;
import dev.seroni.database.seeding.DatabaseSeeders;
import java.util.List;
import java.util.function.Supplier;

/// Adds the migration commands to a [Console]:
///
/// ```java
/// DatabaseCommands.register(console, () -> Migrations.ALL);
/// ```
///
/// - `migrate [--force]` runs the pending migrations.
/// - `migrate:fresh [--force]` drops every table, then runs them all.
/// - `migrate:status` lists each migration with its batch and state.
///
/// When `APP_ENV` is `production` or unset, `migrate` and `migrate:fresh` refuse without
/// `--force` (there is no prompt) and exit with 1. The commands use the bound database.
public final class DatabaseCommands {

  private DatabaseCommands() {}

  public static Console register(Console console, Supplier<List<Migration>> migrations) {
    return console
        .command("migrate", new MigrateCommand(migrations))
        .command("migrate:fresh", new MigrateFreshCommand(migrations))
        .command("migrate:status", new MigrateStatusCommand(migrations))
        .command("schema:dump", new SchemaDumpCommand());
  }

  /// Registers migrations together with database seeders, enabling `db:seed` and `--seed` on
  /// `migrate` and `migrate:fresh`.
  public static Console register(
      Console console,
      Supplier<List<Migration>> migrations,
      Supplier<DatabaseSeeders> seeders) {
    return console
        .command("migrate", new MigrateCommand(migrations, seeders))
        .command("migrate:fresh", new MigrateFreshCommand(migrations, seeders))
        .command("migrate:status", new MigrateStatusCommand(migrations))
        .command("schema:dump", new SchemaDumpCommand())
        .command("db:seed", new DbSeedCommand(seeders));
  }

  /// Registers only `db:seed`.
  public static Console registerSeeders(Console console, Supplier<DatabaseSeeders> seeders) {
    return console.command("db:seed", new DbSeedCommand(seeders));
  }
}
