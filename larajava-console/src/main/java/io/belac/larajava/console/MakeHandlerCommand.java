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

/// Generates a route handler class (single-action or CRUD resource).
@Command(name = "make:handler", description = "Create a new HTTP handler class.")
final class MakeHandlerCommand implements Callable<Integer> {

  private final StubGenerator generator;

  @Parameters(index = "0", description = "Handler class name, e.g. Invoices.")
  @SuppressWarnings("NullAway.Init")
  String name;

  @Option(names = {"-r", "--resource"}, description = "Generate index/show/store/update/destroy methods.")
  boolean resource;

  @Option(names = "--model", description = "Model name to wire into resource methods.")
  @Nullable String model;

  @Option(names = "--force", description = "Overwrite an existing file.")
  boolean force;

  @Spec
  @SuppressWarnings("NullAway.Init")
  CommandSpec spec;

  MakeHandlerCommand(StubGenerator generator) {
    this.generator = generator;
  }

  @Override
  public Integer call() throws IOException {
    PrintWriter out = spec.commandLine().getOut();
    PrintWriter err = spec.commandLine().getErr();
    try {
      TargetName target = Naming.parseTarget(name);
      String basePkg = generator.context().basePackage();
      String pkg = target.packageName(basePkg, "handlers");
      String modelFqn = null;
      String modelSimple = null;
      boolean isResource = resource;
      if (model != null && !model.isBlank()) {
        TargetName modelTarget = Naming.parseTarget(model);
        modelSimple = modelTarget.className();
        modelFqn = modelTarget.packageName(basePkg, "models") + "." + modelSimple;
        isResource = true;
      }
      String source = StubTemplates.handler(pkg, target.className(), isResource, modelFqn, modelSimple);
      GeneratedFile created = generator.writeMainSource(pkg, target.className(), source, force);
      out.println("Created handler: " + generator.relativePath(created.path()));
      out.flush();
      return 0;
    } catch (IllegalArgumentException | IllegalStateException e) {
      err.println(e.getMessage());
      err.flush();
      return 1;
    }
  }
}
