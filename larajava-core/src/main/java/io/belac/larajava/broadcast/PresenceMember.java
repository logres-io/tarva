package io.belac.larajava.broadcast;

import io.belac.larajava.ValueBased;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// Presence channel member metadata returned by a [ChannelAuthorizer] for `presence-*` channels.
@ValueBased
public record PresenceMember(String id, Map<String, @Nullable Object> info) {

  public PresenceMember {
    if (id.isBlank()) {
      throw new IllegalArgumentException("presence member id must not be blank");
    }
    info = Collections.unmodifiableMap(new LinkedHashMap<>(info));
  }

  public static PresenceMember of(String id, Map<String, @Nullable Object> info) {
    return new PresenceMember(id, info);
  }
}
