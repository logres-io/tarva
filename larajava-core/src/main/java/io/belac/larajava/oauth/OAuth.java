package io.belac.larajava.oauth;

/// Static facade forwarding to the active [OAuthManager] (matching Laravel Socialite's
/// `Socialite::driver(...)`).
public final class OAuth {

  private OAuth() {}

  public static OAuthDriver driver(String provider) {
    return OAuthManager.KEY.get().driver(provider);
  }

  public static void register(OAuthProvider provider) {
    OAuthManager.KEY.get().register(provider);
  }
}
