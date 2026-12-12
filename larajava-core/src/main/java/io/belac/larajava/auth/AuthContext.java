package io.belac.larajava.auth;

import org.jspecify.annotations.Nullable;

/// Per-request authentication state bound via [ScopedValue] by [AuthSession], [AuthVia] or
/// [Auth#withUser].
public final class AuthContext {

  static final ScopedValue<AuthContext> CURRENT = ScopedValue.newInstance();
  static final ScopedValue<Authenticatable> ACTING_AS = ScopedValue.newInstance();

  private @Nullable Authenticatable user;
  private final @Nullable UserProvider<?> provider;
  private final String usernameField;
  private final boolean sessionBacked;
  private @Nullable String setRememberCookie;
  private boolean clearRememberCookie;

  AuthContext(
      @Nullable Authenticatable user,
      @Nullable UserProvider<?> provider,
      String usernameField,
      boolean sessionBacked) {
    this.user = user;
    this.provider = provider;
    this.usernameField = usernameField;
    this.sessionBacked = sessionBacked;
  }

  @Nullable Authenticatable user() {
    return user;
  }

  void setUser(@Nullable Authenticatable newUser) {
    this.user = newUser;
  }

  @Nullable UserProvider<?> provider() {
    return provider;
  }

  String usernameField() {
    return usernameField;
  }

  boolean isSessionBacked() {
    return sessionBacked;
  }

  void queueRememberCookie(String cookieValue) {
    this.setRememberCookie = cookieValue;
    this.clearRememberCookie = false;
  }

  void queueForgetRememberCookie() {
    this.setRememberCookie = null;
    this.clearRememberCookie = true;
  }

  @Nullable String pendingRememberCookie() {
    return setRememberCookie;
  }

  boolean shouldClearRememberCookie() {
    return clearRememberCookie;
  }
}
