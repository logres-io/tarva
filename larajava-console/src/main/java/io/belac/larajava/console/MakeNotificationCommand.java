package io.belac.larajava.console;

import java.io.IOException;
import java.io.PrintWriter;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.Spec;

/// Generates a multi-channel `Notification` record.
@Command(name = "make:notification", description = "Create a new Notification record.")
final class MakeNotificationCommand implements Callable<Integer> {

  private final StubGenerator generator;

  @Parameters(index = "0", description = "Notification class name, e.g. InvoicePaid.")
  @SuppressWarnings("NullAway.Init")
  String name;

  @Option(names = "--mail", description = "Include the mail channel.")
  boolean mail;

  @Option(names = "--database", description = "Include the database channel.")
  boolean database;

  @Option(names = "--slack", description = "Include the Slack channel.")
  boolean slack;

  @Option(names = "--force", description = "Overwrite an existing file.")
  boolean force;

  @Spec
  @SuppressWarnings("NullAway.Init")
  CommandSpec spec;

  MakeNotificationCommand(StubGenerator generator) {
    this.generator = generator;
  }

  @Override
  public Integer call() throws IOException {
    PrintWriter out = spec.commandLine().getOut();
    PrintWriter err = spec.commandLine().getErr();
    try {
      TargetName target = Naming.parseTarget(name);
      String pkg = target.packageName(generator.context().basePackage(), "notifications");
      GeneratedFile created = generator.writeMainSource(
          pkg,
          target.className(),
          StubTemplates.notification(pkg, target.className(), mail, database, slack),
          force);
      out.println("Created notification: " + generator.relativePath(created.path()));
      out.flush();
      return 0;
    } catch (IllegalArgumentException | IllegalStateException e) {
      err.println(e.getMessage());
      err.flush();
      return 1;
    }
  }
}
