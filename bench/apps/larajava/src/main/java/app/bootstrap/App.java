package app.bootstrap;

import app.routes.Api;
import io.belac.larajava.config.Env;
import io.belac.larajava.database.Database;
import io.belac.larajava.database.vertx.VertxDatabase;
import io.belac.larajava.foundation.Application;
import io.belac.larajava.http.vertx.VertxHttpServer;

/// Boots the app. `BENCH_DB_BACKEND=vertx` swaps JDBC/HikariCP for the Vert.x SQL client; nothing
/// else in the app changes.
public final class App {

  private App() {}

  public static Application create(Env env) {
    boolean vertx = "vertx".equals(env.get("BENCH_DB_BACKEND"));
    return Application.configure(env)
        .withServices(Database.KEY, vertx ? VertxDatabase::boot : Database::boot)
        .withRouting(Api::routes)
        .withServer(VertxHttpServer.factory())
        .build();
  }
}
