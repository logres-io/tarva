package dev.tarva.http;

import dev.tarva.cache.CacheStore;
import dev.tarva.identity.ApplicationIdentityService;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/// Middleware matching Laravel's maintenance mode (`down` / `up`): returns `503 Service
/// Unavailable` (or a configured status/redirect) with `Retry-After` while allowing configured
/// paths (e.g. `/up`) and secret-cookie bypass holders through.
///
/// Backed by a [MaintenanceStore] (in-memory by default, or file/cache-backed for CLI &
/// multi-replica coordination).
public final class MaintenanceMode implements Middleware {

  public static final String BYPASS_COOKIE = "tarva_maintenance_bypass";

  private final MaintenanceStore store;

  public MaintenanceMode() {
    this(new MemoryMaintenanceStore());
  }

  public MaintenanceMode(MaintenanceStore store) {
    this.store = Objects.requireNonNull(store, "store");
  }

  public static MaintenanceMode of(MaintenanceStore store) {
    return new MaintenanceMode(store);
  }

  public static MaintenanceMode of(MaintenanceState state) {
    Objects.requireNonNull(state, "state");
    return new MaintenanceMode(new MemoryMaintenanceStore(state.toPayload().orElse(null)));
  }

  public static MaintenanceMode fromFile(Path path) {
    return new MaintenanceMode(new FileMaintenanceStore(path));
  }

  public static MaintenanceMode fromCache(CacheStore cache) {
    return new MaintenanceMode(new CacheMaintenanceStore(cache));
  }

  public static MaintenanceMode fromCache(CacheStore cache, String key) {
    return new MaintenanceMode(new CacheMaintenanceStore(cache, key));
  }

  public MaintenanceStore store() {
    return store;
  }

  public void down(int retryAfterSeconds, @Nullable String secret, String... allowedPaths) {
    store.put(MaintenanceState.Payload.of(retryAfterSeconds, secret, allowedPaths));
  }

  public void down(MaintenanceState.Payload payload) {
    store.put(payload);
  }

  public void up() {
    store.delete();
  }

  public boolean isDown() {
    return store.isDown();
  }

  @Override
  public Response handle(Request request, Handler next) throws Exception {
    Optional<MaintenanceState.Payload> maybe = store.get();
    if (maybe.isEmpty()) {
      return next.handle(request);
    }
    MaintenanceState.Payload current = maybe.get();
    if (isAllowed(current.allowedPaths(), request.path())) {
      return next.handle(request);
    }
    String secret = current.secret();
    if (secret != null && !secret.isBlank()) {
      if (request.path().equals("/" + secret)) {
        String token = ApplicationIdentityService.sha256Hex(secret);
        return Response.redirect("/")
            .withCookie(Cookie.of(BYPASS_COOKIE, token, Duration.ofHours(12)));
      }
      String cookie = request.cookie(BYPASS_COOKIE);
      if (cookie != null
          && ApplicationIdentityService.constantTimeEquals(
              cookie, ApplicationIdentityService.sha256Hex(secret))) {
        return next.handle(request);
      }
    }
    String redirect = current.redirect();
    if (redirect != null && !request.path().equals(redirect)) {
      Response response = Response.redirect(redirect);
      if (current.retryAfter() > 0) {
        response = response.withHeader("Retry-After", Integer.toString(current.retryAfter()));
      }
      return response;
    }
    int status = current.status();
    Response response = request.wantsJson()
        ? Response.json(status, Map.of("message", "Service Unavailable"))
        : Response.text("Service Unavailable").withStatus(status);
    if (current.retryAfter() > 0) {
      response = response.withHeader("Retry-After", Integer.toString(current.retryAfter()));
    }
    return response;
  }

  private static boolean isAllowed(Set<String> allowedPaths, String path) {
    if (allowedPaths.isEmpty()) {
      return false;
    }
    if (allowedPaths.contains(path)) {
      return true;
    }
    for (String pattern : allowedPaths) {
      if (pattern.endsWith("/*")) {
        String prefix = pattern.substring(0, pattern.length() - 2);
        if (path.equals(prefix) || path.startsWith(prefix + "/")) {
          return true;
        }
      }
    }
    return false;
  }
}
