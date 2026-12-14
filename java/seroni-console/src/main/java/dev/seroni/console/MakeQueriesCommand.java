package dev.seroni.console;

import java.io.IOException;
import java.io.PrintWriter;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.Spec;

/// Generates a compile-time verified `@SqlQueries` interface.
@Command(name = "make:queries", description = "Create a new @SqlQueries typed SQL interface.")
final class MakeQueriesCommand implements Callable<Integer> {

  private final StubGenerator generator;

  @Parameters(index = "0", description = "Queries interface name, e.g. ReportQueries.")
  @SuppressWarnings("NullAway.Init")
  String name;

  @Option(names = "--force", description = "Overwrite an existing file.")
  boolean force;

  @Spec
  @SuppressWarnings("NullAway.Init")
  CommandSpec spec;

  MakeQueriesCommand(StubGenerator generator) {
    this.generator = generator;
  }

  @Override
  public Integer call() throws IOException {
    PrintWriter out = spec.commandLine().getOut();
    PrintWriter err = spec.commandLine().getErr();
    try {
      TargetName target = Naming.parseTarget(name);
      String pkg = target.packageName(generator.context().basePackage(), "database.queries");
      GeneratedFile created = generator.writeMainSource(
          pkg, target.className(), StubTemplates.queries(pkg, target.className()), force);
      out.println("Created queries: " + generator.relativePath(created.path()));
      out.flush();
      return 0;
    } catch (IllegalArgumentException | IllegalStateException e) {
      err.println(e.getMessage());
      err.flush();
      return 1;
    }
  }
}
