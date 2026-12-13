package dev.seroni.console;

import dev.seroni.foundation.Application;
import dev.seroni.routing.WayfinderGenerator;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Callable;
import org.jspecify.annotations.Nullable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;

/// Generates typed TypeScript route helpers (Wayfinder) from the application's registered routes.
@Command(name = "wayfinder:generate", description = "Generate typed TypeScript route helpers.")
final class WayfinderGenerateCommand implements Callable<Integer> {

  private final Application app;
  private final GeneratorContext context;

  @Spec
  @SuppressWarnings("NullAway.Init")
  CommandSpec spec;

  @Option(names = "--out", description = "Output TypeScript file path (defaults to resources/js/wayfinder/routes.ts)")
  @Nullable Path outFile;

  @Option(names = "--stdout", description = "Print generated TypeScript to stdout instead of writing a file")
  boolean toStdout;

  WayfinderGenerateCommand(Application app, GeneratorContext context) {
    this.app = app;
    this.context = context;
  }

  @Override
  public Integer call() throws IOException {
    String ts = WayfinderGenerator.generateTypeScript(app.routes());
    if (toStdout) {
      spec.commandLine().getOut().print(ts);
      return 0;
    }
    Path target = outFile != null
        ? outFile
        : context.projectRoot().resolve("resources/js/wayfinder/routes.ts");
    Path parent = target.getParent();
    if (parent != null) {
      Files.createDirectories(parent);
    }
    Files.writeString(target, ts, StandardCharsets.UTF_8);
    spec.commandLine().getOut().println("Wrote Wayfinder routes to " + target);
    return 0;
  }
}
