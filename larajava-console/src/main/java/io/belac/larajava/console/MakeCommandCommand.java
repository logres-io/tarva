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

/// Generates a custom picocli console command.
@Command(name = "make:command", description = "Create a new Artisan console command.")
final class MakeCommandCommand implements Callable<Integer> {

  private final StubGenerator generator;

  @Parameters(index = "0", description = "Command class name, e.g. SendDigestCommand.")
  @SuppressWarnings("NullAway.Init")
  String name;

  @Option(names = "--command", description = "CLI command name, e.g. app:send-digest.")
  @Nullable String commandName;

  @Option(names = "--force", description = "Overwrite an existing file.")
  boolean force;

  @Spec
  @SuppressWarnings("NullAway.Init")
  CommandSpec spec;

  MakeCommandCommand(StubGenerator generator) {
    this.generator = generator;
  }

  @Override
  public Integer call() throws IOException {
    PrintWriter out = spec.commandLine().getOut();
    PrintWriter err = spec.commandLine().getErr();
    try {
      TargetName target = Naming.parseTarget(name);
      String pkg = target.packageName(generator.context().basePackage(), "console");
      String resolvedCmd = commandName;
      if (resolvedCmd == null || resolvedCmd.isBlank()) {
        String base = target.className().endsWith("Command")
            && target.className().length() > "Command".length()
            ? target.className().substring(0, target.className().length() - "Command".length())
            : target.className();
        resolvedCmd = "app:" + Naming.kebab(base);
      }
      GeneratedFile created = generator.writeMainSource(
          pkg,
          target.className(),
          StubTemplates.command(pkg, target.className(), resolvedCmd),
          force);
      out.println("Created command: " + generator.relativePath(created.path()));
      out.flush();
      return 0;
    } catch (IllegalArgumentException | IllegalStateException e) {
      err.println(e.getMessage());
      err.flush();
      return 1;
    }
  }
}
