package app.bootstrap;

import app.routes.Api;
import dev.seroni.config.Env;
import dev.seroni.database.Database;
import dev.seroni.database.vertx.VertxDatabase;
import dev.seroni.foundation.Application;
import dev.seroni.http.vertx.VertxHttpServer;

/// Boots the app. `BENCH_DB_BACKEND=vertx` swaps JDBC for the Vert.x SQL client; nothing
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
