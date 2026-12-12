package io.belac.larajava.console;

import java.io.IOException;
import java.io.PrintWriter;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.Spec;

/// Generates a JUnit 6 feature or unit test class.
@Command(name = "make:test", description = "Create a new JUnit 6 test class.")
final class MakeTestCommand implements Callable<Integer> {

  private final StubGenerator generator;

  @Parameters(index = "0", description = "Test class name, e.g. InvoicesTest.")
  @SuppressWarnings("NullAway.Init")
  String name;

  @Option(names = "--unit", description = "Create a plain unit test instead of an HTTP feature test.")
  boolean unit;

  @Option(names = "--force", description = "Overwrite an existing file.")
  boolean force;

  @Spec
  @SuppressWarnings("NullAway.Init")
  CommandSpec spec;

  MakeTestCommand(StubGenerator generator) {
    this.generator = generator;
  }

  @Override
  public Integer call() throws IOException {
    PrintWriter out = spec.commandLine().getOut();
    PrintWriter err = spec.commandLine().getErr();
    try {
      TargetName target = Naming.parseTarget(name);
      String className = target.className().endsWith("Test")
          ? target.className()
          : target.className() + "Test";
      String pkg = target.packageName(generator.context().basePackage(), "");
      GeneratedFile created = generator.writeTestSource(
          pkg, className, StubTemplates.test(pkg, className, unit), force);
      out.println("Created test: " + generator.relativePath(created.path()));
      out.flush();
      return 0;
    } catch (IllegalArgumentException | IllegalStateException e) {
      err.println(e.getMessage());
      err.flush();
      return 1;
    }
  }
}
