package dev.tarva.console;

import dev.tarva.http.FileMaintenanceStore;
import dev.tarva.http.MaintenanceState;
import dev.tarva.http.MaintenanceStore;
import java.io.PrintWriter;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import org.jspecify.annotations.Nullable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;

/// Puts the application into maintenance mode by writing a maintenance payload to the bound
/// [MaintenanceStore] or `storage/framework/down` (overridable via `--path`).
@Command(name = "down", description = "Put the application into maintenance mode")
final class DownCommand implements Callable<Integer> {

  private final GeneratorContext context;

  @Option(
      names = "--retry",
      description = "The number of seconds after which the request may be retried")
  int retryAfter;

  @Option(
      names = "--secret",
      description = "The secret phrase that may be used to bypass maintenance mode")
  @Nullable String secret;

  @Option(
      names = "--except",
      split = ",",
      description = "Path excluded from maintenance mode (repeatable or comma-separated)")
  List<String> except = new ArrayList<>();

  @Option(
      names = "--status",
      description = "The HTTP status code returned while in maintenance mode (default: 503)")
  int status = MaintenanceState.Payload.DEFAULT_STATUS;

  @Option(
      names = "--redirect",
      description = "The path that users should be redirected to while in maintenance mode")
  @Nullable String redirect;

  @Option(
      names = "--path",
      description = "Path to the maintenance mode file (defaults to storage/framework/down)")
  @Nullable Path path;

  @Spec
  @SuppressWarnings("NullAway.Init")
  CommandSpec spec;

  DownCommand(GeneratorContext context) {
    this.context = context;
  }

  @Override
  public Integer call() {
    PrintWriter out = spec.commandLine().getOut();
    PrintWriter err = spec.commandLine().getErr();
    try {
      if (retryAfter < 0) {
        err.println("--retry must not be negative: " + retryAfter);
        return 1;
      }
      if (status < 100 || status > 599) {
        err.println("--status must be a valid HTTP status code (100-599): " + status);
        return 1;
      }
      Set<String> allowed = new LinkedHashSet<>();
      for (String p : except) {
        String trimmed = p.strip();
        if (!trimmed.isEmpty()) {
          allowed.add(trimmed.startsWith("/") ? trimmed : "/" + trimmed);
        }
      }
      MaintenanceState.Payload payload =
          new MaintenanceState.Payload(retryAfter, secret, allowed, status, redirect);
      MaintenanceStore store = resolveStore(context, path);
      store.put(payload);
      out.println("Application is now in maintenance mode.");
      return 0;
    } finally {
      resetOptions();
    }
  }

  private void resetOptions() {
    retryAfter = 0;
    secret = null;
    except = new ArrayList<>();
    status = MaintenanceState.Payload.DEFAULT_STATUS;
    redirect = null;
    path = null;
  }

  static MaintenanceStore resolveStore(GeneratorContext context, @Nullable Path explicitPath) {
    if (explicitPath != null) {
      return new FileMaintenanceStore(explicitPath);
    }
    if (MaintenanceStore.KEY.isBound()) {
      return MaintenanceStore.KEY.get();
    }
    return new FileMaintenanceStore(context.projectRoot().resolve(FileMaintenanceStore.DEFAULT_PATH));
  }
}
