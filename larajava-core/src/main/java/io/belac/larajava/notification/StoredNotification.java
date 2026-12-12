package io.belac.larajava.notification;

import io.belac.larajava.ValueBased;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/// A persisted notification stored by `"database"` (or in-memory) notification channels.
@ValueBased
public record StoredNotification(
    String id,
    String type,
    String notifiableType,
    String notifiableId,
    String dataJson,
    @Nullable Instant readAt,
    Instant createdAt) {

  public boolean isUnread() {
    return readAt == null;
  }
}
