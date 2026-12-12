package io.belac.larajava.session;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;

/// In-memory session store, ideal for tests. Expiration uses the application's injected clock.
public final class MemorySessionStore implements SessionStore {

  private final InstantSource clock;
  private final ConcurrentHashMap<String, MemorySessionEntry> sessions = new ConcurrentHashMap<>();

  public MemorySessionStore(InstantSource clock) {
    this.clock = clock;
  }

  @Override
  public @Nullable String read(String id, Duration lifetime) {
    MemorySessionEntry entry = sessions.get(id);
    if (entry == null) {
      return null;
    }
    if (isExpired(entry, lifetime)) {
      sessions.remove(id, entry);
      return null;
    }
    return entry.payload();
  }

  @Override
  public void write(
      String id,
      String payload,
      Duration lifetime,
      SessionIdentity identity,
      boolean existing) {
    MemorySessionEntry updated = new MemorySessionEntry(payload, clock.instant(), identity.userId());
    if (existing) {
      sessions.computeIfPresent(id, (k, old) -> updated);
    } else {
      sessions.put(id, updated);
    }
  }

  @Override
  public void destroy(String id) {
    sessions.remove(id);
  }

  @Override
  public void collectGarbage(Duration lifetime) {
    Iterator<Map.Entry<String, MemorySessionEntry>> it = sessions.entrySet().iterator();
    while (it.hasNext()) {
      Map.Entry<String, MemorySessionEntry> entry = it.next();
      if (isExpired(entry.getValue(), lifetime)) {
        it.remove();
      }
    }
  }

  @Override
  public void destroyOthers(String userId, String keepSessionId) {
    sessions.entrySet().removeIf(
        e -> !e.getKey().equals(keepSessionId) && userId.equals(e.getValue().userId()));
  }

  public int size() {
    return sessions.size();
  }

  private boolean isExpired(MemorySessionEntry entry, Duration lifetime) {
    return entry.lastActivity().plus(lifetime).isBefore(clock.instant());
  }
}
