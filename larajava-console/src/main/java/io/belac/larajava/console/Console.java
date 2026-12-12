package io.belac.larajava.console;

import io.belac.larajava.foundation.Application;
import java.io.PrintWriter;
import java.util.LinkedHashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import picocli.CommandLine;

/// Runs a command against an application:
///
/// ```java
/// public static void main(String[] args) {
///   Application app = App.create();
///   System.exit(Console.of(app).command("greet", new GreetCommand()).run(args));
/// }
/// ```
///
/// Commands run with the app's services bound, so they read them as handlers do.
public final class Console {

  private final Application app;
  private final Map<String, Object> commands = new LinkedHashMap<>();
  private @Nullable PrintWriter out;
  private @Nullable PrintWriter err;

  private Console(Application app) {
    this.app = app;
    commands.put("serve", new ServeCommand(app));
    commands.put("route:list", new RouteListCommand(app));
    commands.put("about", new AboutCommand(app));
    commands.put("key:generate", new KeyGenerateCommand(app));
    commands.put("schedule:run", new ScheduleRunCommand());
    commands.put("schedule:list", new ScheduleListCommand(app));
    commands.put("schedule:work", new ScheduleWorkCommand(app));
    commands.put("queue:work", new QueueWorkCommand(app));
    commands.put("queue:failed", new QueueFailedCommand());
    commands.put("queue:retry", new QueueRetryCommand());
    commands.put("queue:flush", new QueueFlushCommand());
  }

  public static Console of(Application app) {
    return new Console(app);
  }

  /// Adds a picocli command (a class annotated with `@Command` that implements `Callable`).
  public Console command(String name, Object command) {
    commands.put(name, command);
    return this;
  }

  /// Redirects standard output for commands (useful in tests and embedded tooling).
  public Console out(PrintWriter out) {
    this.out = out;
    return this;
  }

  /// Redirects error output for commands.
  public Console err(PrintWriter err) {
    this.err = err;
    return this;
  }

  /// Runs the command the arguments name and returns its exit code.
  public int run(String... args) {
    CommandLine cli = new CommandLine(new RootCommand(app.name()));
    commands.forEach(cli::addSubcommand);
    if (out != null) {
      cli.setOut(out);
    }
    if (err != null) {
      cli.setErr(err);
    }
    cli.setExecutionStrategy(
        parsed -> {
          try {
            return app.call(() -> new CommandLine.RunLast().execute(parsed));
          } catch (RuntimeException e) {
            throw e;
          } catch (Exception e) {
            throw new CommandLine.ExecutionException(parsed.commandSpec().commandLine(),
                "command failed", e);
          }
        });
    return cli.execute(args);
  }
}
