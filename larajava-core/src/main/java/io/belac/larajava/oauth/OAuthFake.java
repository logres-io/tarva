package io.belac.larajava.oauth;

import io.belac.larajava.foundation.Application;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;

/// Test double intercepting [OAuth#driver(String)] callbacks to return scripted [OAuthUser]s
/// without contacting external identity providers.
public final class OAuthFake implements AutoCloseable {

  private final OAuthManager manager;
  private final ConcurrentHashMap<String, OAuthUser> users = new ConcurrentHashMap<>();

  private OAuthFake(OAuthManager manager) {
    this.manager = manager;
    manager.installFake(this);
  }

  public static OAuthFake on(Application app) {
    OAuthManager[] ref = new OAuthManager[1];
    app.run(() -> ref[0] = OAuthManager.KEY.get());
    return new OAuthFake(ref[0]);
  }

  public OAuthFake user(String provider, OAuthUser user) {
    users.put(provider.toLowerCase(Locale.ROOT), user);
    return this;
  }

  @Nullable OAuthUser userFor(String provider) {
    return users.get(provider);
  }

  @Override
  public void close() {
    manager.installFake(null);
  }
}
