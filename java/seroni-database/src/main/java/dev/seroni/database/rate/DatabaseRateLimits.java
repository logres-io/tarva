package dev.seroni.database.rate;

import dev.seroni.database.Database;
import dev.seroni.foundation.BootContext;
import dev.seroni.rate.RateLimiter;

/// Boots a database-backed [RateLimiter] for `withServices(RateLimiter.KEY, DatabaseRateLimits::boot)`.
public final class DatabaseRateLimits {

  private DatabaseRateLimits() {}

  public static RateLimiter boot(BootContext ctx) {
    Database db = ctx.service(Database.KEY);
    String table = ctx.config().string("rate.table", RateLimitSchema.DEFAULT_TABLE);
    return new RateLimiter(new DatabaseRateLimitStore(db, table), ctx.clock());
  }
}
