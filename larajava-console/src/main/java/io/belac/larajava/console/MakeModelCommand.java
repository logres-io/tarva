package io.belac.larajava.console;

import java.io.IOException;
import java.io.PrintWriter;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.Spec;

/// Generates a `@Model` record (and optionally its migration, form inputs, and policy).
@Command(name = "make:model", description = "Create a new @Model record.")
final class MakeModelCommand implements Callable<Integer> {

  private final StubGenerator generator;

  @Parameters(index = "0", description = "Model name, e.g. Post or Admin/Post.")
  @SuppressWarnings("NullAway.Init")
  String name;

  @Option(names = {"-m", "--migration"}, description = "Also create a migration for the model.")
  boolean migration;

  @Option(names = {"-r", "--input"}, description = "Also create Store<Model> input request.")
  boolean input;

  @Option(names = {"-p", "--policy"}, description = "Also create a policy for the model.")
  boolean policy;

  @Option(names = {"-a", "--all"}, description = "Create migration, input, and policy too.")
  boolean all;

  @Option(names = "--force", description = "Overwrite existing files.")
  boolean force;

  @Spec
  @SuppressWarnings("NullAway.Init")
  CommandSpec spec;

  MakeModelCommand(StubGenerator generator) {
    this.generator = generator;
  }

  @Override
  public Integer call() throws IOException {
    PrintWriter out = spec.commandLine().getOut();
    PrintWriter err = spec.commandLine().getErr();
    try {
      TargetName target = Naming.parseTarget(name);
      String basePkg = generator.context().basePackage();
      String modelPkg = target.packageName(basePkg, "models");
      String modelName = target.className();
      String modelFqn = modelPkg + "." + modelName;

      GeneratedFile created = generator.writeMainSource(
          modelPkg, modelName, StubTemplates.model(modelPkg, modelName), force);
      out.println("Created model: " + generator.relativePath(created.path()));

      if (migration || all) {
        String table = Naming.tableName(modelName);
        String migClass = "Create" + Naming.studly(table) + "Table";
        String migPkg = basePkg + ".database.migrations";
        String migId = Naming.migrationTimestamp(generator.context().clock())
            + "_create_" + table + "_table";
        GeneratedFile migFile = generator.writeMainSource(
            migPkg, migClass, StubTemplates.migration(migPkg, migClass, table, null), force);
        out.println("Created migration: " + generator.relativePath(migFile.path()));
        if (generator.registerMigration(migPkg, migId, migClass)) {
          out.println("Registered migration in Migrations.java: " + migId);
        }
      }

      if (input || all) {
        String inputName = "Store" + modelName;
        String inputPkg = target.packageName(basePkg, "http.requests");
        GeneratedFile inputFile = generator.writeMainSource(
            inputPkg, inputName, StubTemplates.formInput(inputPkg, inputName, null, null), force);
        out.println("Created input: " + generator.relativePath(inputFile.path()));
      }

      if (policy || all) {
        String policyName = modelName + "Policy";
        String policyPkg = target.packageName(basePkg, "policies");
        GeneratedFile policyFile = generator.writeMainSource(
            policyPkg,
            policyName,
            StubTemplates.policy(policyPkg, policyName, modelFqn, modelName),
            force);
        out.println("Created policy: " + generator.relativePath(policyFile.path()));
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
