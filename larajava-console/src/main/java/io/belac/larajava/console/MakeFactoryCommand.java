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

/// Generates a model factory class extending `Factory<Model>`.
@Command(name = "make:factory", description = "Create a new model factory class.")
final class MakeFactoryCommand implements Callable<Integer> {

  private final StubGenerator generator;

  @Parameters(index = "0", description = "Factory class name, e.g. PostFactory.")
  @SuppressWarnings("NullAway.Init")
  String name;

  @Option(names = "--model", description = "Model name created by the factory.")
  @Nullable String model;

  @Option(names = "--force", description = "Overwrite an existing file.")
  boolean force;

  @Spec
  @SuppressWarnings("NullAway.Init")
  CommandSpec spec;

  MakeFactoryCommand(StubGenerator generator) {
    this.generator = generator;
  }

  @Override
  public Integer call() throws IOException {
    PrintWriter out = spec.commandLine().getOut();
    PrintWriter err = spec.commandLine().getErr();
    try {
      TargetName target = Naming.parseTarget(name);
      String basePkg = generator.context().basePackage();
      String pkg = target.packageName(basePkg, "database.factories");
      String className = target.className();
      String inferredModel = model != null && !model.isBlank()
          ? Naming.parseTarget(model).className()
          : (className.endsWith("Factory") && className.length() > "Factory".length()
              ? className.substring(0, className.length() - "Factory".length())
              : className);
      String modelFqn = basePkg + ".models." + inferredModel;
      GeneratedFile created = generator.writeMainSource(
          pkg,
          className,
          StubTemplates.factory(pkg, className, modelFqn, inferredModel),
          force);
      out.println("Created factory: " + generator.relativePath(created.path()));
      out.flush();
      return 0;
    } catch (IllegalArgumentException | IllegalStateException e) {
      err.println(e.getMessage());
      err.flush();
      return 1;
    }
  }
}
