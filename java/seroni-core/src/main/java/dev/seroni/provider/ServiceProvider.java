package dev.seroni.provider;

import dev.seroni.foundation.Application;
import dev.seroni.foundation.ApplicationBuilder;

/// Modular package/plugin lifecycle hook (matching Laravel's `ServiceProvider`).
///
/// Providers are registered explicitly via `ApplicationBuilder.withProvider(...)` (no reflection or
/// classpath scanning): [#register(ApplicationBuilder)] runs during configuration to bind services,
/// middleware, routes, or exception hooks, and [#boot(Application)] runs inside `app.run(...)` once
/// all services are ready.
public interface ServiceProvider {

  default String name() {
    return getClass().getSimpleName();
  }

  /// Registers services, middleware, routes, or exception hooks on `builder`.
  default void register(ApplicationBuilder builder) {}

  /// Runs after the application and all services have booted (inside `app.run(...)`).
  default void boot(Application app) {}
}
