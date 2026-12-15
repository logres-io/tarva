package dev.tarva.http;

import dev.tarva.ValueBased;
import java.util.Set;
import org.jspecify.annotations.Nullable;

@ValueBased
public record MaintenanceState(
    boolean active,
    int retryAfterSeconds,
    @Nullable String secret,
    Set<String> allowedPaths) {

  public MaintenanceState {
    allowedPaths = Set.copyOf(allowedPaths);
  }

  public static MaintenanceState up() {
    return new MaintenanceState(false, 0, null, Set.of());
  }
}
