package io.belac.larajava.database.rate;

import io.belac.larajava.database.schema.Schema;

/// Schema helper creating the `rate_limits` table used by [DatabaseRateLimitStore].
public final class RateLimitSchema {

  public static final String DEFAULT_TABLE = "rate_limits";

  private RateLimitSchema() {}

  public static void createTable() {
    createTable(DEFAULT_TABLE);
  }

  public static void createTable(String table) {
    Schema.create(table, t -> {
      t.string("bucket_key").primary();
      t.string("base_key").index();
      t.doubleColumn("tokens");
      t.bigInteger("updated_at_nanos");
      t.bigInteger("expires_at_nanos").index();
    });
  }
}
