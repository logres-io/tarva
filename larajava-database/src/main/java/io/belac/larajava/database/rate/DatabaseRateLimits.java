package io.belac.larajava.database.rate;

import io.belac.larajava.database.Database;
import io.belac.larajava.foundation.BootContext;
import io.belac.larajava.rate.RateLimiter;

/// Boots a database-backed [RateLimiter] for `withServices(RateLimiter.KEY, DatabaseRateLimits::boot)`.
public final class DatabaseRateLimits {

  private DatabaseRateLimits() {}

  public static RateLimiter boot(BootContext ctx) {
    Database db = ctx.service(Database.KEY);
    String table = ctx.config().string("rate.table", RateLimitSchema.DEFAULT_TABLE);
    return new RateLimiter(new DatabaseRateLimitStore(db, table), ctx.clock());
  }
}
