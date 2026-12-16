package dev.tarva.http;

import dev.tarva.foundation.ServiceKey;
import java.util.Optional;

/// Shared persistence backend for [MaintenanceMode], allowing HTTP servers and CLI commands
/// (`down` / `up`) to coordinate maintenance state across processes or replicas.
public interface MaintenanceStore {

  /// Service key for binding a shared [MaintenanceStore] on an [dev.tarva.foundation.Application].
  ServiceKey<MaintenanceStore> KEY = ServiceKey.create("maintenance");

  /// Activates maintenance mode with `payload`.
  void put(MaintenanceState.Payload payload);

  /// Returns the active maintenance payload, or empty when the application is up.
  Optional<MaintenanceState.Payload> get();

  /// Deactivates maintenance mode and removes any stored payload.
  void delete();

  /// Whether maintenance mode is currently active.
  default boolean isDown() {
    return get().isPresent();
  }
}
