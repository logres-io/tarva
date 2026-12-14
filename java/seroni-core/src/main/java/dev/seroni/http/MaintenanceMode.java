package dev.seroni.http;

import dev.seroni.identity.ApplicationIdentityService;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;

/// Middleware matching Laravel's maintenance mode (`down` / `up`): returns `503 Service
/// Unavailable` with `Retry-After` while allowing configured paths (e.g. `/up`) and secret-cookie
/// bypass holders through.
public final class MaintenanceMode implements Middleware {

  public static final String BYPASS_COOKIE = "seroni_maintenance_bypass";

  private final AtomicReference<MaintenanceState> state =
      new AtomicReference<>(MaintenanceState.up());

  public void down(int retryAfterSeconds, @Nullable String secret, String... allowedPaths) {
    state.set(new MaintenanceState(true, retryAfterSeconds, secret, Set.of(allowedPaths)));
  }

  public void up() {
    state.set(MaintenanceState.up());
  }

  public boolean isDown() {
    return state.get().active();
  }

  @Override
  public Response handle(Request request, Handler next) throws Exception {
    MaintenanceState current = state.get();
    if (!current.active()) {
      return next.handle(request);
    }
    if (current.allowedPaths().contains(request.path())) {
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
    Response response = request.wantsJson()
        ? Response.json(503, Map.of("message", "Service Unavailable"))
        : Response.text("Service Unavailable").withStatus(503);
    if (current.retryAfterSeconds() > 0) {
      response = response.withHeader("Retry-After", Integer.toString(current.retryAfterSeconds()));
    }
    return response;
  }
}
