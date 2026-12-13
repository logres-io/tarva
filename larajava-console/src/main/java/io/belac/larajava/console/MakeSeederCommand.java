package io.belac.larajava.console;

import java.io.IOException;
import java.io.PrintWriter;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.Spec;

/// Generates a database seeder class implementing `Seeder`.
@Command(name = "make:seeder", description = "Create a new database seeder class.")
final class MakeSeederCommand implements Callable<Integer> {

  private final StubGenerator generator;

  @Parameters(index = "0", description = "Seeder class name, e.g. DatabaseSeeder.")
  @SuppressWarnings("NullAway.Init")
  String name;

  @Option(names = "--force", description = "Overwrite an existing file.")
  boolean force;

  @Spec
  @SuppressWarnings("NullAway.Init")
  CommandSpec spec;

  MakeSeederCommand(StubGenerator generator) {
    this.generator = generator;
  }

  @Override
  public Integer call() throws IOException {
    PrintWriter out = spec.commandLine().getOut();
    PrintWriter err = spec.commandLine().getErr();
    try {
      TargetName target = Naming.parseTarget(name);
      String basePkg = generator.context().basePackage();
      String pkg = target.packageName(basePkg, "database.seeders");
      GeneratedFile created = generator.writeMainSource(
          pkg,
          target.className(),
          StubTemplates.seeder(pkg, target.className()),
          force);
      out.println("Created seeder: " + generator.relativePath(created.path()));
      out.flush();
      return 0;
    } catch (IllegalArgumentException | IllegalStateException e) {
      err.println(e.getMessage());
      err.flush();
      return 1;
    }
  }
}
