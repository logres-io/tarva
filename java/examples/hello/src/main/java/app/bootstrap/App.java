package app.bootstrap;

import app.middleware.RequireToken;
import app.routes.Api;
import app.routes.Web;
import app.services.Services;
import dev.seroni.config.Env;
import dev.seroni.database.Database;
import dev.seroni.foundation.Application;
import dev.seroni.foundation.ApplicationBuilder;
import dev.seroni.http.vertx.VertxHttpServer;
import dev.seroni.inertia.InertiaMiddleware;
import dev.seroni.view.ViewRegistry;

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
        .withServices(ViewRegistry.KEY, ctx -> ViewRegistry.of(new AppShellViewEngine()))
        .withServices(Services.KEY, Services::boot)
        .withMiddleware(m -> m
            .alias("token", new RequireToken())
            .alias("inertia", InertiaMiddleware.builder().build())
            .group("api", "token"))
        .withRouting(Web::routes)
        .withRouting(Api::routes)
        .withServer(VertxHttpServer.factory());
  }
}
