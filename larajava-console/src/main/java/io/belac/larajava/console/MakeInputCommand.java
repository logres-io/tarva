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

/// Generates a typed `@Input` form request or `@QueryInput` filter record.
@Command(name = "make:input", description = "Create a new @Input or @QueryInput record.")
final class MakeInputCommand implements Callable<Integer> {

  private final StubGenerator generator;

  @Parameters(index = "0", description = "Input class name, e.g. StoreInvoice.")
  @SuppressWarnings("NullAway.Init")
  String name;

  @Option(names = "--fills", description = "Target model class name for @Input(fills = ...).")
  @Nullable String fills;

  @Option(names = "--query", description = "Generate a lenient @QueryInput filter record.")
  boolean query;

  @Option(names = "--force", description = "Overwrite an existing file.")
  boolean force;

  @Spec
  @SuppressWarnings("NullAway.Init")
  CommandSpec spec;

  MakeInputCommand(StubGenerator generator) {
    this.generator = generator;
  }

  @Override
  public Integer call() throws IOException {
    PrintWriter out = spec.commandLine().getOut();
    PrintWriter err = spec.commandLine().getErr();
    try {
      TargetName target = Naming.parseTarget(name);
      String basePkg = generator.context().basePackage();
      String pkg = target.packageName(basePkg, "http.requests");
      String source;
      if (query) {
        source = StubTemplates.queryInput(pkg, target.className());
      } else {
        String fillsFqn = null;
        String fillsSimple = null;
        if (fills != null && !fills.isBlank()) {
          TargetName modelTarget = Naming.parseTarget(fills);
          fillsSimple = modelTarget.className();
          fillsFqn = modelTarget.packageName(basePkg, "models") + "." + fillsSimple;
        }
        source = StubTemplates.formInput(pkg, target.className(), fillsFqn, fillsSimple);
      }
      GeneratedFile created = generator.writeMainSource(pkg, target.className(), source, force);
      out.println("Created input: " + generator.relativePath(created.path()));
      out.flush();
      return 0;
    } catch (IllegalArgumentException | IllegalStateException e) {
      err.println(e.getMessage());
      err.flush();
      return 1;
    }
  }
}
