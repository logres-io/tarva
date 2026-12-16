package dev.tarva.console;

import dev.tarva.foundation.Application;
import java.io.PrintWriter;
import java.nio.file.Path;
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
  private final GeneratorContext generatorContext;
  private final Map<String, Object> commands = new LinkedHashMap<>();
  private @Nullable PrintWriter out;
  private @Nullable PrintWriter err;

  private Console(Application app) {
    this.app = app;
    this.generatorContext = new GeneratorContext(app.clock());
    StubGenerator generator = new StubGenerator(generatorContext);
    commands.put("serve", new ServeCommand(app));
    commands.put("route:list", new RouteListCommand(app));
    commands.put("about", new AboutCommand(app));
    commands.put("down", new DownCommand(generatorContext));
    commands.put("up", new UpCommand(generatorContext));
    commands.put("key:generate", new KeyGenerateCommand(app));
    commands.put("schedule:run", new ScheduleRunCommand());
    commands.put("schedule:list", new ScheduleListCommand(app));
    commands.put("schedule:work", new ScheduleWorkCommand(app));
    commands.put("queue:work", new QueueWorkCommand(app));
    commands.put("queue:failed", new QueueFailedCommand());
    commands.put("queue:retry", new QueueRetryCommand());
    commands.put("queue:flush", new QueueFlushCommand());
    commands.put("make:model", new MakeModelCommand(generator));
    commands.put("make:migration", new MakeMigrationCommand(generator));
    commands.put("make:input", new MakeInputCommand(generator));
    commands.put("make:handler", new MakeHandlerCommand(generator));
    commands.put("make:middleware", new MakeMiddlewareCommand(generator));
    commands.put("make:job", new MakeJobCommand(generator));
    commands.put("make:mail", new MakeMailCommand(generator));
    commands.put("make:notification", new MakeNotificationCommand(generator));
    commands.put("make:event", new MakeEventCommand(generator));
    commands.put("make:policy", new MakePolicyCommand(generator));
    commands.put("make:command", new MakeCommandCommand(generator));
    commands.put("make:test", new MakeTestCommand(generator));
    commands.put("make:factory", new MakeFactoryCommand(generator));
    commands.put("make:seeder", new MakeSeederCommand(generator));
    commands.put("make:queries", new MakeQueriesCommand(generator));
    commands.put("make:provider", new MakeProviderCommand(generator));
    commands.put("docs", new DocsCommand());
    commands.put("skills:install", new SkillsInstallCommand(generatorContext));
    commands.put("wayfinder:generate", new WayfinderGenerateCommand(app, generatorContext));
    commands.put("openapi:generate", new OpenApiGenerateCommand(app, generatorContext));
  }

  public static Console of(Application app) {
    return new Console(app);
  }

  /// Sets the project root directory for `make:*` source generators (defaults to the current
  /// working directory).
  public Console projectRoot(Path root) {
    generatorContext.setProjectRoot(root);
    return this;
  }

  /// Sets the base Java package for `make:*` source generators (defaults to auto-detection from
  /// `src/main/java/**/Main.java`, or `"app"`).
  public Console basePackage(String basePackage) {
    generatorContext.setBasePackage(basePackage);
    return this;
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
    // picocli reads a command's annotations by reflection when it is added. A named command
    // needs only its own, so `serve` does not pay for the other twenty-odd at every start; the
    // whole list is read only to print it, or to find a command by an alias.
    Object named = args.length > 0 ? commands.get(args[0]) : null;
    if (named != null) {
      cli.addSubcommand(args[0], named);
    } else {
      commands.forEach(cli::addSubcommand);
    }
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
