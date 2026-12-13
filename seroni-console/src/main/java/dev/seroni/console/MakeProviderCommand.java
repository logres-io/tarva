package dev.seroni.console;

import java.io.IOException;
import java.io.PrintWriter;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.Spec;

/// Generates a [dev.seroni.provider.ServiceProvider] class.
@Command(name = "make:provider", description = "Create a new ServiceProvider class.")
final class MakeProviderCommand implements Callable<Integer> {

  private final StubGenerator generator;

  @Parameters(index = "0", description = "Provider class name, e.g. BillingServiceProvider.")
  @SuppressWarnings("NullAway.Init")
  String name;

  @Option(names = "--force", description = "Overwrite an existing file.")
  boolean force;

  @Spec
  @SuppressWarnings("NullAway.Init")
  CommandSpec spec;

  MakeProviderCommand(StubGenerator generator) {
    this.generator = generator;
  }

  @Override
  public Integer call() throws IOException {
    PrintWriter out = spec.commandLine().getOut();
    PrintWriter err = spec.commandLine().getErr();
    try {
      TargetName target = Naming.parseTarget(name);
      String pkg = target.packageName(generator.context().basePackage(), "providers");
      GeneratedFile created = generator.writeMainSource(
          pkg, target.className(), StubTemplates.provider(pkg, target.className()), force);
      out.println("Created provider: " + generator.relativePath(created.path()));
      out.flush();
      return 0;
    } catch (IllegalArgumentException | IllegalStateException e) {
      err.println(e.getMessage());
      err.flush();
      return 1;
    }
  }
}
