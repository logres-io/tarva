package app;

import static org.assertj.core.api.Assertions.assertThat;

import io.belac.larajava.config.Env;
import io.belac.larajava.console.Console;
import io.belac.larajava.foundation.Application;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/// Verifies that database-backed `make:*` templates (`make:model`, `make:migration`,
/// `make:input --fills`, `make:handler --model`, `make:policy --model`, `make:test`) compile
/// cleanly with Java 27 and `-Werror`.
final class MakeGeneratedCodeCompilesTest {

  @TempDir
  Path tempDir;

  @Test
  void databaseAndFeatureGeneratorsCompileWithZeroWarnings() throws IOException {
    try (Application app = Application.configure(Env.of(Map.of("APP_ENV", "testing")))
        .withClock(InstantSource.fixed(Instant.parse("2026-12-12T10:15:30Z")))
        .build()) {
      assertRunOk(app, "make:model", "Invoice", "--all");
      assertRunOk(app, "make:migration", "add_paid_at_to_invoices_table");
      assertRunOk(app, "make:handler", "Invoices", "--model=Invoice");
      assertRunOk(app, "make:factory", "InvoiceFactory");
      assertRunOk(app, "make:seeder", "InvoiceSeeder");
      assertRunOk(app, "make:test", "InvoicesFeatureTest");
    }

    List<Path> javaFiles = new ArrayList<>();
    try (Stream<Path> walk = Files.walk(tempDir.resolve("src"))) {
      walk.filter(p -> p.toString().endsWith(".java")).forEach(javaFiles::add);
    }
    assertThat(javaFiles).isNotEmpty();

    JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
    assertThat(compiler).isNotNull();
    DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
    Path outClasses = tempDir.resolve("out");
    Files.createDirectories(outClasses);
    try (StandardJavaFileManager fm = compiler.getStandardFileManager(diagnostics, null, StandardCharsets.UTF_8)) {
      Iterable<? extends JavaFileObject> units = fm.getJavaFileObjectsFromPaths(javaFiles);
      List<String> options = List.of(
          "--release", "27",
          "-Xlint:all,-serial,-processing,-try,-classfile",
          "-Werror",
          "-classpath", System.getProperty("java.class.path"),
          "-d", outClasses.toString());
      Boolean ok = compiler.getTask(null, fm, diagnostics, options, null, units).call();
      List<String> messages = diagnostics.getDiagnostics().stream()
          .map(d -> d.getKind() + ": " + d.getSource() + ":" + d.getLineNumber() + " " + d.getMessage(null))
          .toList();
      assertThat(ok).withFailMessage("Compilation failed:\n" + String.join("\n", messages)).isTrue();
      assertThat(diagnostics.getDiagnostics().stream()
          .filter(d -> d.getKind() == Diagnostic.Kind.ERROR || d.getKind() == Diagnostic.Kind.WARNING)
          .toList()).isEmpty();
    }
  }

  private void assertRunOk(Application app, String... args) {
    StringWriter err = new StringWriter();
    int code = Console.of(app)
        .projectRoot(tempDir)
        .out(new PrintWriter(new StringWriter(), true))
        .err(new PrintWriter(err, true))
        .run(args);
    assertThat(code).withFailMessage("Failed %s: %s", List.of(args), err).isZero();
  }
}
