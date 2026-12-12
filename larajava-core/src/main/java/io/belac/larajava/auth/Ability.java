package io.belac.larajava.auth;

/// An authorization rule for a logged-in user. Guests are denied automatically before [#decide]
/// runs, so `user` is never `null`.
@FunctionalInterface
public interface Ability<U extends Authenticatable> {

  AuthResponse decide(U user);
}
