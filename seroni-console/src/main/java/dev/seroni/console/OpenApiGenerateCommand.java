package dev.seroni.console;

import dev.seroni.foundation.Application;
import dev.seroni.routing.OpenApiGenerator;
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

/// Generates an OpenAPI 3.1.0 JSON specification from the application's registered routes.
@Command(name = "openapi:generate", description = "Generate an OpenAPI 3.1.0 specification.")
final class OpenApiGenerateCommand implements Callable<Integer> {

  private final Application app;
  private final GeneratorContext context;

  @Spec
  @SuppressWarnings("NullAway.Init")
  CommandSpec spec;

  @Option(names = "--out", description = "Output JSON file path (defaults to openapi.json)")
  @Nullable Path outFile;

  @Option(names = "--version", defaultValue = "1.0.0", description = "API version")
  String apiVersion;

  @Option(names = "--stdout", description = "Print OpenAPI JSON to stdout instead of writing a file")
  boolean toStdout;

  OpenApiGenerateCommand(Application app, GeneratorContext context) {
    this.app = app;
    this.context = context;
  }

  @Override
  public Integer call() throws IOException {
    String json = OpenApiGenerator.create(app.name(), apiVersion).toJson(app.routes());
    if (toStdout) {
      spec.commandLine().getOut().println(json);
      return 0;
    }
    Path target = outFile != null ? outFile : context.projectRoot().resolve("openapi.json");
    Path parent = target.getParent();
    if (parent != null) {
      Files.createDirectories(parent);
    }
    Files.writeString(target, json, StandardCharsets.UTF_8);
    spec.commandLine().getOut().println("Wrote OpenAPI 3.1 spec to " + target);
    return 0;
  }
}
