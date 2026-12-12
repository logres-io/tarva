package io.belac.larajava.console;

import io.belac.larajava.foundation.Application;
import io.belac.larajava.http.Method;
import io.belac.larajava.routing.Route;
import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.stream.Collectors;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Spec;

/// Lists the routes: methods, path, name and middleware.
@Command(name = "route:list", description = "List all registered routes.")
final class RouteListCommand implements Callable<Integer> {

  private final Application app;

  @Spec
  @SuppressWarnings("NullAway.Init")
  CommandSpec spec;

  RouteListCommand(Application app) {
    this.app = app;
  }

  @Override
  public Integer call() {
    List<String[]> rows = new ArrayList<>();
    rows.add(new String[] {"METHOD", "URI", "NAME", "MIDDLEWARE"});
    for (Route r : app.routes().routes()) {
      List<Method> methods = new ArrayList<>(r.methods());
      if (methods.contains(Method.GET) && !methods.contains(Method.HEAD)) {
        methods.add(1, Method.HEAD);
      }
      rows.add(new String[] {
        methods.stream().map(Enum::name).collect(Collectors.joining("|")),
        r.uri(),
        r.name() == null ? "" : r.name(),
        String.join(", ", r.middleware())
      });
    }
    int[] widths = new int[4];
    for (String[] row : rows) {
      for (int i = 0; i < 4; i++) {
        widths[i] = Math.max(widths[i], row[i].length());
      }
    }
    PrintWriter out = spec.commandLine().getOut();
    for (String[] row : rows) {
      StringBuilder line = new StringBuilder();
      for (int i = 0; i < 4; i++) {
        line.append(row[i]).append(" ".repeat(widths[i] - row[i].length() + 2));
      }
      out.println(line.toString().stripTrailing());
    }
    out.println();
    out.println("Showing [" + app.routes().routes().size() + "] routes");
    out.flush();
    return 0;
  }
}
