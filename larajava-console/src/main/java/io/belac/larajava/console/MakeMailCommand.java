package io.belac.larajava.console;

import java.io.IOException;
import java.io.PrintWriter;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.Spec;

/// Generates a typed `Mailable` record.
@Command(
    name = "make:mail",
    aliases = {"make:mailable"},
    description = "Create a new Mailable record.")
final class MakeMailCommand implements Callable<Integer> {

  private final StubGenerator generator;

  @Parameters(index = "0", description = "Mailable class name, e.g. WelcomeMail.")
  @SuppressWarnings("NullAway.Init")
  String name;

  @Option(names = "--force", description = "Overwrite an existing file.")
  boolean force;

  @Spec
  @SuppressWarnings("NullAway.Init")
  CommandSpec spec;

  MakeMailCommand(StubGenerator generator) {
    this.generator = generator;
  }

  @Override
  public Integer call() throws IOException {
    PrintWriter out = spec.commandLine().getOut();
    PrintWriter err = spec.commandLine().getErr();
    try {
      TargetName target = Naming.parseTarget(name);
      String pkg = target.packageName(generator.context().basePackage(), "mail");
      GeneratedFile created = generator.writeMainSource(
          pkg, target.className(), StubTemplates.mail(pkg, target.className()), force);
      out.println("Created mailable: " + generator.relativePath(created.path()));
      out.flush();
      return 0;
    } catch (IllegalArgumentException | IllegalStateException e) {
      err.println(e.getMessage());
      err.flush();
      return 1;
    }
  }
}
