package app.bootstrap;

import app.middleware.RequireToken;
import app.routes.Api;
import app.routes.Web;
import app.services.Services;
import dev.tarva.config.Env;
import dev.tarva.database.Database;
import dev.tarva.foundation.Application;
import dev.tarva.foundation.ApplicationBuilder;
import dev.tarva.http.vertx.VertxHttpServer;
import dev.tarva.inertia.InertiaMiddleware;
import dev.tarva.view.ViewRegistry;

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
