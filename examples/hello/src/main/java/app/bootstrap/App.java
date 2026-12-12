package app.bootstrap;

import app.middleware.RequireToken;
import app.routes.Api;
import app.routes.Web;
import app.services.Services;
import io.belac.larajava.config.Env;
import io.belac.larajava.database.Database;
import io.belac.larajava.foundation.Application;
import io.belac.larajava.foundation.ApplicationBuilder;
import io.belac.larajava.http.vertx.VertxHttpServer;

/// Boots the app, like `bootstrap/app.go` in Laravel Go.
public final class App {

  private App() {}

  public static Application create(Env env) {
    return configure(env).build();
  }

  /// The configuration without building, so tests can swap the clock.
  public static ApplicationBuilder configure(Env env) {
    return Application.configure(env)
        .withServices(Database.KEY, Database::boot)
        .withServices(Services.KEY, Services::boot)
        .withMiddleware(m -> m
            .alias("token", new RequireToken())
            .group("api", "token"))
        .withRouting(Web::routes)
        .withRouting(Api::routes)
        .withServer(VertxHttpServer.factory());
  }
}
