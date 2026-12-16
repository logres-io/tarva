package dev.tarva.http;

import dev.tarva.ValueBased;
import java.util.Optional;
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

  public static MaintenanceState of(Payload payload) {
    return payload.toState();
  }

  /// Converts this state to a [Payload] if active, or empty when the application is up.
  public Optional<Payload> toPayload() {
    if (!active) {
      return Optional.empty();
    }
    return Optional.of(
        new Payload(retryAfterSeconds, secret, allowedPaths, Payload.DEFAULT_STATUS, null));
  }

  /// Serializable maintenance mode payload stored in a [MaintenanceStore] (JSON file, cache, or
  /// memory) while the application is down.
  @ValueBased
  public record Payload(
      int retryAfter,
      @Nullable String secret,
      Set<String> allowedPaths,
      int status,
      @Nullable String redirect) {

    public static final int DEFAULT_STATUS = 503;

    public Payload {
      if (retryAfter < 0) {
        throw new IllegalArgumentException("retryAfter must not be negative: " + retryAfter);
      }
      allowedPaths = allowedPaths == null ? Set.of() : Set.copyOf(allowedPaths);
      if (status == 0) {
        status = DEFAULT_STATUS;
      }
      if (status < 100 || status > 599) {
        throw new IllegalArgumentException("status must be a valid HTTP status code: " + status);
      }
      if (secret != null && secret.isBlank()) {
        secret = null;
      }
      if (redirect != null && redirect.isBlank()) {
        redirect = null;
      }
    }

    public static Payload defaults() {
      return new Payload(0, null, Set.of(), DEFAULT_STATUS, null);
    }

    public static Payload of(int retryAfter, @Nullable String secret, String... allowedPaths) {
      return new Payload(retryAfter, secret, Set.of(allowedPaths), DEFAULT_STATUS, null);
    }

    public MaintenanceState toState() {
      return new MaintenanceState(true, retryAfter, secret, allowedPaths);
    }
  }
}
