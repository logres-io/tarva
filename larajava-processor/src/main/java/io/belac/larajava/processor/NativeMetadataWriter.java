package io.belac.larajava.processor;

import java.io.IOException;
import java.io.Writer;
import java.util.Collection;
import java.util.Set;
import java.util.TreeSet;
import javax.annotation.processing.ProcessingEnvironment;
import javax.tools.Diagnostic;
import javax.tools.FileObject;
import javax.tools.StandardLocation;

/// Emits GraalVM native-image `reflect-config.json` reachability metadata for processor-generated
/// `@Model` and `@Input` records so Jackson and framework metadata work under native-image without
/// manual tracing-agent runs.
final class NativeMetadataWriter {

  private NativeMetadataWriter() {}

  static void writeReflectConfig(
      ProcessingEnvironment env, String relativePath, Collection<String> classNames) {
    if (classNames.isEmpty()) {
      return;
    }
    Set<String> sorted = new TreeSet<>(classNames);
    StringBuilder json = new StringBuilder();
    json.append("[\n");
    boolean first = true;
    for (String className : sorted) {
      if (!first) {
        json.append(",\n");
      }
      first = false;
      json.append("  {\n");
      json.append("    \"name\": \"").append(escape(className)).append("\",\n");
      json.append("    \"allDeclaredConstructors\": true,\n");
      json.append("    \"allDeclaredMethods\": true,\n");
      json.append("    \"allDeclaredFields\": true\n");
      json.append("  }");
    }
    json.append("\n]\n");

    try {
      FileObject file =
          env.getFiler().createResource(StandardLocation.CLASS_OUTPUT, "", relativePath);
      try (Writer w = file.openWriter()) {
        w.write(json.toString());
      }
    } catch (IOException e) {
      env.getMessager()
          .printMessage(
              Diagnostic.Kind.WARNING,
              "cannot write GraalVM reachability metadata " + relativePath + ": " + e.getMessage());
    }
  }

  private static String escape(String s) {
    return s.replace("\\", "\\\\").replace("\"", "\\\"");
  }
}
