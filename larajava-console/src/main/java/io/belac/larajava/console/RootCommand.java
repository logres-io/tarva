package io.belac.larajava.console;

import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Spec;

/// The top level: with no command, prints the list of commands.
@Command(mixinStandardHelpOptions = true, description = "Run a command against the app.")
final class RootCommand implements Callable<Integer> {

  private final String appName;

  @Spec
  @SuppressWarnings("NullAway.Init")
  CommandSpec spec;

  RootCommand(String appName) {
    this.appName = appName;
  }

  @Override
  public Integer call() {
    spec.commandLine().getOut().println(appName);
    spec.commandLine().usage(spec.commandLine().getOut());
    return 0;
  }
}
