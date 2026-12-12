package io.belac.larajava.console;

import java.io.IOException;
import java.io.PrintWriter;
import java.util.concurrent.Callable;
import org.jspecify.annotations.Nullable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.Spec;

/// Generates a migration class and registers it in `Migrations.java` when present.
@Command(name = "make:migration", description = "Create a new database migration.")
final class MakeMigrationCommand implements Callable<Integer> {

  private final StubGenerator generator;

  @Parameters(index = "0", description = "Migration name, e.g. create_invoices_table.")
  @SuppressWarnings("NullAway.Init")
  String name;

  @Option(names = "--create", description = "The table to be created.")
  @Nullable String createTable;

  @Option(names = "--table", description = "The table to migrate.")
  @Nullable String alterTable;

  @Option(names = "--force", description = "Overwrite an existing file.")
  boolean force;

  @Spec
  @SuppressWarnings("NullAway.Init")
  CommandSpec spec;

  MakeMigrationCommand(StubGenerator generator) {
    this.generator = generator;
  }

  @Override
  public Integer call() throws IOException {
    PrintWriter out = spec.commandLine().getOut();
    PrintWriter err = spec.commandLine().getErr();
    try {
      TargetName target = Naming.parseTarget(name);
      String basePkg = generator.context().basePackage();
      String migPkg = target.packageName(basePkg, "database.migrations");
      String className = target.className();
      String snakeName = Naming.snake(className);

      String resolvedCreate = createTable;
      String resolvedAlter = alterTable;
      if (resolvedCreate == null && resolvedAlter == null) {
        if (snakeName.startsWith("create_") && snakeName.endsWith("_table")
            && snakeName.length() > "create__table".length()) {
          resolvedCreate = snakeName.substring("create_".length(), snakeName.length() - "_table".length());
        } else if ((snakeName.startsWith("add_") || snakeName.startsWith("alter_"))
            && snakeName.contains("_to_")
            && snakeName.endsWith("_table")) {
          int idx = snakeName.lastIndexOf("_to_");
          resolvedAlter = snakeName.substring(idx + 4, snakeName.length() - "_table".length());
        }
      }

      String migId = Naming.migrationTimestamp(generator.context().clock()) + "_" + snakeName;
      GeneratedFile created = generator.writeMainSource(
          migPkg,
          className,
          StubTemplates.migration(migPkg, className, resolvedCreate, resolvedAlter),
          force);
      out.println("Created migration: " + generator.relativePath(created.path()));
      if (generator.registerMigration(migPkg, migId, className)) {
        out.println("Registered migration in Migrations.java: " + migId);
      }
      out.flush();
      return 0;
    } catch (IllegalArgumentException | IllegalStateException e) {
      err.println(e.getMessage());
      err.flush();
      return 1;
    }
  }
}
