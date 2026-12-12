package io.belac.larajava.database.session;

import io.belac.larajava.database.Database;
import io.belac.larajava.foundation.BootContext;
import io.belac.larajava.session.SessionConfig;
import io.belac.larajava.session.SessionManager;
import java.util.Locale;

/// Service factory for [SessionManager] that supports `SESSION_DRIVER=database` alongside the
/// built-in `cookie`, `memory` and `file` drivers:
///
/// ```java
/// Application.configure()
///     .withServices(Database.KEY, Database::boot)
///     .withServices(Encrypter.KEY, Encrypter::boot)
///     .withServices(SessionManager.KEY, DatabaseSessions::boot)
/// ```
public final class DatabaseSessions {

  private DatabaseSessions() {}

  public static SessionManager boot(BootContext ctx) {
    SessionConfig config = SessionConfig.from(ctx.config());
    if ("database".equals(config.driver().toLowerCase(Locale.ROOT))) {
      Database db = ctx.service(Database.KEY);
      return SessionManager.bootWithStore(
          ctx, config, new DatabaseSessionStore(db, config.table(), ctx.clock()));
    }
    return SessionManager.boot(ctx);
  }
}
