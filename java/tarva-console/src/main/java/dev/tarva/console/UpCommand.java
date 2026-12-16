package dev.tarva.console;

import dev.tarva.http.MaintenanceStore;
import java.io.PrintWriter;
import java.nio.file.Path;
import java.util.concurrent.Callable;
import org.jspecify.annotations.Nullable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;

/// Brings the application out of maintenance mode by clearing the bound [MaintenanceStore] or
/// deleting `storage/framework/down` (overridable via `--path`).
@Command(name = "up", description = "Bring the application out of maintenance mode")
final class UpCommand implements Callable<Integer> {

  private final GeneratorContext context;

  @Option(
      names = "--path",
      description = "Path to the maintenance mode file (defaults to storage/framework/down)")
  @Nullable Path path;

  @Spec
  @SuppressWarnings("NullAway.Init")
  CommandSpec spec;

  UpCommand(GeneratorContext context) {
    this.context = context;
  }

  @Override
  public Integer call() {
    PrintWriter out = spec.commandLine().getOut();
    try {
      MaintenanceStore store = DownCommand.resolveStore(context, path);
      if (!store.isDown()) {
        out.println("Application is already up.");
        return 0;
      }
      store.delete();
      out.println("Application is now live.");
      return 0;
    } finally {
      path = null;
    }
  }
}
