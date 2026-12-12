package io.belac.larajava.console;

import io.belac.larajava.foundation.Application;
import java.io.PrintWriter;
import java.lang.management.ManagementFactory;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Spec;

/// Shows the app's environment, runtime and thread settings.
@Command(name = "about", description = "Show the application's environment and runtime.")
final class AboutCommand implements Callable<Integer> {

  private final Application app;

  @Spec
  @SuppressWarnings("NullAway.Init")
  CommandSpec spec;

  AboutCommand(Application app) {
    this.app = app;
  }

  @Override
  public Integer call() {
    PrintWriter out = spec.commandLine().getOut();
    Runtime rt = Runtime.getRuntime();
    row(out, "Application", app.name());
    row(out, "Environment", app.environment());
    row(out, "Debug", Boolean.toString(app.debug()));
    row(out, "Routes", Integer.toString(app.routes().routes().size()));
    row(out, "Java", System.getProperty("java.version") + " (" + System.getProperty("java.vm.name") + ")");
    row(out, "Max heap", (rt.maxMemory() / (1024 * 1024)) + " MB");
    row(out, "CPU threads", app.threads().cpuThreads() + " platform, idle ones stop after 30s");
    row(out, "I/O threads", "virtual, one per task");
    row(out, "JVM flags", String.join(" ", ManagementFactory.getRuntimeMXBean().getInputArguments()));
    out.flush();
    return 0;
  }

  private static void row(PrintWriter out, String label, String value) {
    out.println(String.format("  %-13s %s", label, value));
  }
}
