package io.belac.larajava.session;

import io.belac.larajava.ValueBased;
import org.jspecify.annotations.Nullable;

/// Metadata recorded alongside a server-side session for active-device listings and sign-out of
/// other devices.
@ValueBased
public record SessionIdentity(
    @Nullable String userId,
    @Nullable String ipAddress,
    @Nullable String userAgent) {

  public static final SessionIdentity EMPTY = new SessionIdentity(null, null, null);
}
