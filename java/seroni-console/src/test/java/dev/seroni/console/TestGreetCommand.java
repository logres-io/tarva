package dev.seroni.console;

import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;
import picocli.CommandLine.Model.CommandSpec;

@Command(name = "demo:greet", description = "Greets a user or fails on demand")
final class TestGreetCommand implements Callable<Integer> {

  @Spec
  CommandSpec spec;

  @Option(names = "--name", defaultValue = "World")
  String name;

  @Option(names = "--fail")
  boolean fail;

  @Override
  public Integer call() {
    if (fail) {
      spec.commandLine().getErr().println("Something went wrong for " + name);
      return 2;
    }
    spec.commandLine().getOut().println("Hello, " + name + "!");
    spec.commandLine().getOut().println("Done.");
    return 0;
  }
}
