package io.belac.larajava.auth;

import org.jspecify.annotations.Nullable;

/// An authorization rule that also decides for guests (`user` is `null` when nobody is logged in).
@FunctionalInterface
public interface GuestAbility<U extends Authenticatable> {

  AuthResponse decide(@Nullable U user);
}
