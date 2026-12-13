package io.belac.larajava.oauth;

import io.belac.larajava.config.Config;
import io.belac.larajava.foundation.BootContext;
import io.belac.larajava.foundation.ServiceKey;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;

/// Manages registered [OAuthProvider]s (auto-booting `github` and `google` from `GITHUB_*` /
/// `GOOGLE_*` environment keys when configured). Bound via [OAuthManager#KEY].
public final class OAuthManager {

  public static final ServiceKey<OAuthManager> KEY = ServiceKey.create("oauth");

  private final ConcurrentHashMap<String, OAuthProvider> providers = new ConcurrentHashMap<>();
  private volatile @Nullable OAuthFake fake;

  public OAuthManager() {}

  public static OAuthManager boot(BootContext ctx) {
    OAuthManager manager = new OAuthManager();
    Config cfg = ctx.config();

    String ghId = cfg.string("github.client_id", "");
    String ghSecret = cfg.string("github.client_secret", "");
    String ghRedirect = cfg.string("github.redirect_uri", "");
    if (!ghId.isBlank() && !ghSecret.isBlank() && !ghRedirect.isBlank()) {
      manager.register(new GitHubProvider(OAuthConfig.of(ghId, ghSecret, ghRedirect)));
    }

    String googleId = cfg.string("google.client_id", "");
    String googleSecret = cfg.string("google.client_secret", "");
    String googleRedirect = cfg.string("google.redirect_uri", "");
    if (!googleId.isBlank() && !googleSecret.isBlank() && !googleRedirect.isBlank()) {
      manager.register(new GoogleProvider(OAuthConfig.of(googleId, googleSecret, googleRedirect)));
    }

    return manager;
  }

  public OAuthManager register(OAuthProvider provider) {
    providers.put(provider.name().toLowerCase(Locale.ROOT), provider);
    return this;
  }

  public OAuthDriver driver(String name) {
    String key = name.toLowerCase(Locale.ROOT);
    OAuthFake activeFake = fake;
    OAuthUser faked = activeFake != null ? activeFake.userFor(key) : null;
    OAuthProvider provider = providers.get(key);
    if (provider == null) {
      if (faked != null) {
        provider =
            new GenericOAuthProvider(
                key,
                OAuthConfig.of("fake-id", "fake-secret", "https://example.test/callback"),
                "https://example.test/oauth/authorize",
                "https://example.test/oauth/token",
                "https://example.test/oauth/userinfo",
                java.util.List.of());
      } else {
        throw new OAuthException(
            "OAuth provider '" + name + "' is not configured (available: " + providers.keySet() + ")");
      }
    }
    return new OAuthDriver(provider, faked);
  }

  void installFake(@Nullable OAuthFake oauthFake) {
    this.fake = oauthFake;
  }
}
