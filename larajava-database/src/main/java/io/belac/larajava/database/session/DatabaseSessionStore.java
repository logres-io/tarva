package io.belac.larajava.database.session;

import io.belac.larajava.database.Database;
import io.belac.larajava.database.NotFoundException;
import io.belac.larajava.database.Row;
import io.belac.larajava.database.Values;
import io.belac.larajava.session.SessionIdentity;
import io.belac.larajava.session.SessionStore;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// Stores sessions in a SQL table (`sessions` by default), recording user ID, IP address, user
/// agent and last activity timestamp.
public final class DatabaseSessionStore implements SessionStore {

  private final Database db;
  private final String table;
  private final InstantSource clock;

  public DatabaseSessionStore(Database db, String table, InstantSource clock) {
    this.db = db;
    this.table = table;
    this.clock = clock;
  }

  public DatabaseSessionStore(Database db, InstantSource clock) {
    this(db, "sessions", clock);
  }

  @Override
  public @Nullable String read(String id, Duration lifetime) {
    Row row;
    try {
      row = db.table(table)
          .select("payload", "last_activity")
          .whereEq("id", id)
          .first(Row.class);
    } catch (NotFoundException e) {
      return null;
    }
    Instant lastActivity = row.instant("last_activity");
    if (lastActivity.plus(lifetime).isBefore(clock.instant())) {
      destroy(id);
      return null;
    }
    return row.string("payload");
  }

  @Override
  public void write(
      String id,
      String payload,
      Duration lifetime,
      SessionIdentity identity,
      boolean existing) {
    Instant now = clock.instant();
    if (existing) {
      db.table(table)
          .whereEq("id", id)
          .update(Values.of(
              "user_id", identity.userId(),
              "ip_address", identity.ipAddress(),
              "user_agent", identity.userAgent(),
              "payload", payload,
              "last_activity", now));
    } else {
      db.table(table)
          .upsert(
              List.of(Values.of(
                  "id", id,
                  "user_id", identity.userId(),
                  "ip_address", identity.ipAddress(),
                  "user_agent", identity.userAgent(),
                  "payload", payload,
                  "last_activity", now)),
              List.of("id"),
              null);
    }
  }

  @Override
  public void destroy(String id) {
    db.table(table).whereEq("id", id).delete();
  }

  @Override
  public void collectGarbage(Duration lifetime) {
    db.table(table).whereLt("last_activity", clock.instant().minus(lifetime)).delete();
  }

  @Override
  public void destroyOthers(String userId, String keepSessionId) {
    db.table(table)
        .whereEq("user_id", userId)
        .whereNe("id", keepSessionId)
        .delete();
  }
}
