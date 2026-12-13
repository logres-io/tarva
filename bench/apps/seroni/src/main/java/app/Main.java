package app;

import app.bootstrap.App;
import dev.seroni.config.Env;
import dev.seroni.console.Console;
import dev.seroni.foundation.Application;
import java.nio.file.Path;

/// The command line: `serve`, `route:list`, `about`.
public final class Main {

  private Main() {}

  public static void main(String[] args) {
    Application app = App.create(Env.load(Path.of("").toAbsolutePath()));
    int code = Console.of(app).run(args);
    if (args.length == 0 || !args[0].equals("serve")) {
      app.close();
    }
    System.exit(code);
  }
}
