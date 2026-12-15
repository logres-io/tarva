package app.bootstrap;

import app.routes.Api;
import dev.tarva.config.Env;
import dev.tarva.database.Database;
import dev.tarva.database.vertx.VertxDatabase;
import dev.tarva.foundation.Application;
import dev.tarva.http.vertx.VertxHttpServer;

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
