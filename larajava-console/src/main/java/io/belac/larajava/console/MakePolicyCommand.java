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

/// Generates an authorization policy class returning typed `Ability` instances.
@Command(name = "make:policy", description = "Create a new authorization policy class.")
final class MakePolicyCommand implements Callable<Integer> {

  private final StubGenerator generator;

  @Parameters(index = "0", description = "Policy class name, e.g. PostPolicy.")
  @SuppressWarnings("NullAway.Init")
  String name;

  @Option(names = "--model", description = "Model name guarded by the policy.")
  @Nullable String model;

  @Option(names = "--force", description = "Overwrite an existing file.")
  boolean force;

  @Spec
  @SuppressWarnings("NullAway.Init")
  CommandSpec spec;

  MakePolicyCommand(StubGenerator generator) {
    this.generator = generator;
  }

  @Override
  public Integer call() throws IOException {
    PrintWriter out = spec.commandLine().getOut();
    PrintWriter err = spec.commandLine().getErr();
    try {
      TargetName target = Naming.parseTarget(name);
      String basePkg = generator.context().basePackage();
      String pkg = target.packageName(basePkg, "policies");
      String modelFqn = null;
      String modelSimple = null;
      if (model != null && !model.isBlank()) {
        TargetName modelTarget = Naming.parseTarget(model);
        modelSimple = modelTarget.className();
        modelFqn = modelTarget.packageName(basePkg, "models") + "." + modelSimple;
      }
      GeneratedFile created = generator.writeMainSource(
          pkg,
          target.className(),
          StubTemplates.policy(pkg, target.className(), modelFqn, modelSimple),
          force);
      out.println("Created policy: " + generator.relativePath(created.path()));
      out.flush();
      return 0;
    } catch (IllegalArgumentException | IllegalStateException e) {
      err.println(e.getMessage());
      err.flush();
      return 1;
    }
  }
}
