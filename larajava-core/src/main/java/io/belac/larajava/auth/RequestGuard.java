package io.belac.larajava.auth;

import io.belac.larajava.http.Request;
import org.jspecify.annotations.Nullable;

/// A stateless authentication function (for example bearer-token or API-key lookup), used with
/// [AuthVia]. Returns the authenticated user, or `null` when the request is unauthenticated.
@FunctionalInterface
public interface RequestGuard<U extends Authenticatable> {

  @Nullable U authenticate(Request request);
}
