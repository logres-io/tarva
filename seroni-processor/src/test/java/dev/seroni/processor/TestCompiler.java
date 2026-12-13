package dev.seroni.processor;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.StandardLocation;
import javax.tools.ToolProvider;

/// Runs javac in-process over in-memory sources, with the test's own class path, writing into
/// a directory of the caller's.
final class TestCompiler {

  private TestCompiler() {}

  /// Compiles `sources` with [ModelProcessor] and [InputProcessor], or without any processor
  /// when `process` is false.
  /// `classPath` adds entries before the test's class path.
  static Compilation compile(
      Path dir, boolean process, List<String> options, List<Path> classPath,
      List<? extends JavaFileObject> sources) {
    JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
    DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
    Path classes = dir.resolve("classes");
    Path generated = dir.resolve("generated");
    try (StandardJavaFileManager files =
        javac.getStandardFileManager(diagnostics, Locale.ROOT, StandardCharsets.UTF_8)) {
      Files.createDirectories(classes);
      Files.createDirectories(generated);
      files.setLocationFromPaths(StandardLocation.CLASS_OUTPUT, List.of(classes));
      files.setLocationFromPaths(StandardLocation.SOURCE_OUTPUT, List.of(generated));
      StringBuilder path = new StringBuilder();
      for (Path p : classPath) {
        path.append(p).append(File.pathSeparator);
      }
      path.append(System.getProperty("java.class.path"));
      List<String> all = new ArrayList<>(List.of(
          "--release", String.valueOf(Runtime.version().feature()),
          "-parameters",
          "-classpath", path.toString()));
      if (!process) {
        all.add("-proc:none");
      }
      all.addAll(options);
      JavaCompiler.CompilationTask task = javac.getTask(null, files, diagnostics, all, null, sources);
      if (process) {
        task.setProcessors(
            List.of(new ModelProcessor(), new InputProcessor(), new SqlQueriesProcessor()));
      }
      boolean success = task.call();
      return new Compilation(success, diagnostics.getDiagnostics(), read(generated), classes);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /// Runs only the processor, as `-proc:only`.
  static Compilation process(Path dir, SourceFile... sources) {
    return compile(dir, true, List.of("-proc:only"), List.of(), List.of(sources));
  }

  private static Map<String, String> read(Path root) throws IOException {
    Map<String, String> out = new TreeMap<>();
    try (Stream<Path> paths = Files.walk(root)) {
      for (Path p : paths.filter(Files::isRegularFile).toList()) {
        out.put(root.relativize(p).toString().replace(File.separatorChar, '/'),
            Files.readString(p));
      }
    }
    return out;
  }
}
