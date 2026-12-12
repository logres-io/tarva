package io.belac.larajava.session;

import java.time.Duration;
import org.jspecify.annotations.Nullable;

/// Marker store for `SESSION_DRIVER=cookie`. The session payload is encrypted and stored directly
/// in the browser's session cookie by [SessionManager] and [StartSession], requiring no
/// server-side storage.
public final class CookieSessionStore implements SessionStore {

  public static final CookieSessionStore INSTANCE = new CookieSessionStore();

  private CookieSessionStore() {}

  @Override
  public @Nullable String read(String id, Duration lifetime) {
    return null;
  }

  @Override
  public void write(
      String id,
      String payload,
      Duration lifetime,
      SessionIdentity identity,
      boolean existing) {}

  @Override
  public void destroy(String id) {}
}
