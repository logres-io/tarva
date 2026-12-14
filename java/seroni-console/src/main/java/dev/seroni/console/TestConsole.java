package dev.seroni.console;

import dev.seroni.foundation.Application;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Path;

/// Runs console commands in tests with captured output and fluent assertions, matching Laravel's
/// `$this->artisan(...)` helper.
///
/// ```java
/// TestConsole.of(app)
///     .artisan("route:list")
///     .assertSuccessful()
///     .expectsOutputToContain("/health");
/// ```
public final class TestConsole {

  private final Console console;

  private TestConsole(Console console) {
    this.console = console;
  }

  /// Creates a console tester wrapping a fresh [Console] for `app`.
  public static TestConsole of(Application app) {
    return new TestConsole(Console.of(app));
  }

  /// Creates a console tester wrapping an existing configured [Console] (for example one with
  /// custom commands, database commands, or generator paths already registered).
  public static TestConsole of(Console console) {
    return new TestConsole(console);
  }

  /// Registers a custom picocli command on the wrapped [Console].
  public TestConsole command(String name, Object command) {
    console.command(name, command);
    return this;
  }

  /// Sets the project root directory for `make:*` source generators.
  public TestConsole projectRoot(Path root) {
    console.projectRoot(root);
    return this;
  }

  /// Sets the base Java package for `make:*` source generators.
  public TestConsole basePackage(String basePackage) {
    console.basePackage(basePackage);
    return this;
  }

  /// Runs a console command with `args`, captures stdout and stderr, and returns a
  /// [PendingCommand] for fluent assertions.
  public PendingCommand artisan(String... args) {
    StringWriter stdout = new StringWriter();
    StringWriter stderr = new StringWriter();
    PrintWriter outWriter = new PrintWriter(stdout, true);
    PrintWriter errWriter = new PrintWriter(stderr, true);
    console.out(outWriter).err(errWriter);
    int exitCode = console.run(args);
    outWriter.flush();
    errWriter.flush();
    return new PendingCommand(exitCode, stdout.toString(), stderr.toString());
  }

  /// Alias for [#artisan(String...)].
  public PendingCommand call(String... args) {
    return artisan(args);
  }
}
