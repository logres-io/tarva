package app;

import app.bootstrap.App;
import app.database.migrations.Migrations;
import io.belac.larajava.config.Env;
import io.belac.larajava.console.Console;
import io.belac.larajava.database.migrations.DatabaseCommands;
import io.belac.larajava.foundation.Application;
import java.nio.file.Path;

/// The command line: `serve`, `route:list`, `about`, `migrate`, `migrate:fresh`,
/// `migrate:status`.
public final class Main {

  private Main() {}

  public static void main(String[] args) {
    Application app = App.create(Env.load(Path.of("").toAbsolutePath()));
    int code = DatabaseCommands.register(Console.of(app), () -> Migrations.ALL).run(args);
    if (args.length == 0 || !args[0].equals("serve")) {
      app.close();
    }
    System.exit(code);
  }
}
