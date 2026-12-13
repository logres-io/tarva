package io.belac.larajava.broadcast;

import io.belac.larajava.http.Request;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// Authorizes a subscription to a private or presence channel.
///
/// Return `Boolean.TRUE` to allow a `private-*` channel, a [PresenceMember] (or non-empty `Map`
/// containing `"id"`) to allow a `presence-*` channel, or `Boolean.FALSE` / `null` to deny (403).
@FunctionalInterface
public interface ChannelAuthorizer {

  @Nullable Object authorize(Request request, Map<String, String> params);
}
