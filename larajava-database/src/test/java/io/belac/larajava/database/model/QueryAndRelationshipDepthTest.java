package io.belac.larajava.database.model;

import static org.assertj.core.api.Assertions.assertThat;

import io.belac.larajava.concurrent.Threads;
import io.belac.larajava.config.Env;
import io.belac.larajava.database.DB;
import io.belac.larajava.database.Database;
import io.belac.larajava.database.DatabaseConfig;
import io.belac.larajava.database.Dialect;
import io.belac.larajava.database.TimePrecision;
import io.belac.larajava.database.Values;
import io.belac.larajava.database.query.Query;
import io.belac.larajava.database.schema.Schema;
import io.belac.larajava.foundation.Application;
import io.belac.larajava.json.Json;
import io.belac.larajava.testing.MutableClock;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class QueryAndRelationshipDepthTest {

  private static final Instant START = Instant.parse("2026-12-13T10:15:30.987654321Z");

  private static Application openApp(Path dir, Map<String, String> extraEnv) throws Exception {
    String url = "sqlite:" + dir.resolve("depth.db").toAbsolutePath();
    java.util.HashMap<String, String> env = new java.util.HashMap<>(extraEnv);
    env.put("DATABASE_URL", url);
    Application app = Application.configure(Env.of(env))
        .withThreads(Threads.create(1))
        .withClock(new MutableClock(START))
        .withServices(Database.KEY, Database::boot)
        .build();
    app.call(() -> {
      Schema.create("shop_customers", t -> {
        t.id();
        t.string("name");
        t.text("profile").nullable();
        t.text("badges").nullable();
        t.text("attrs").nullable();
        t.timestamp("created_at");
        t.timestamp("updated_at");
      });
      Schema.create("shop_orders", t -> {
        t.id();
        t.bigInteger("customer_id");
        t.string("status");
        t.decimal("amount", 10, 2);
        t.timestamp("deleted_at").nullable();
      });
      return null;
    });
    return app;
  }

  @Test
  void subqueriesUnionsInOrderOfAndLocks(@TempDir Path dir) throws Exception {
    try (Application app = openApp(dir, Map.of())) {
      app.call(() -> {
        ShopCustomer alice = Models.create(ShopCustomer.class, Values.of(ShopCustomer_.NAME, "Alice"));
        ShopCustomer bob = Models.create(ShopCustomer.class, Values.of(ShopCustomer_.NAME, "Bob"));
        ShopCustomer carol = Models.create(ShopCustomer.class, Values.of(ShopCustomer_.NAME, "Carol"));

        Models.create(ShopOrder.class, Values.of(
            ShopOrder_.CUSTOMER_ID, alice.id(), ShopOrder_.STATUS, "paid", ShopOrder_.AMOUNT, new BigDecimal("100.00")));
        Models.create(ShopOrder.class, Values.of(
            ShopOrder_.CUSTOMER_ID, alice.id(), ShopOrder_.STATUS, "paid", ShopOrder_.AMOUNT, new BigDecimal("50.00")));
        Models.create(ShopOrder.class, Values.of(
            ShopOrder_.CUSTOMER_ID, bob.id(), ShopOrder_.STATUS, "pending", ShopOrder_.AMOUNT, new BigDecimal("25.00")));

        // whereIn subquery
        List<Long> paidIds = DB.table("shop_customers")
            .whereIn("id", DB.table("shop_orders").select("customer_id").whereEq("status", "paid"))
            .pluck(Long.class, "id");
        assertThat(paidIds).containsExactly(alice.id());

        // whereNotExists subquery
        List<String> noOrders = DB.table("shop_customers")
            .whereNotExists(
                DB.table("shop_orders").selectRaw("1").whereColumn("shop_orders.customer_id", "=", "shop_customers.id"))
            .pluck(String.class, "name");
        assertThat(noOrders).containsExactly("Carol");

        // whereSub scalar comparison
        List<BigDecimal> aboveAvg = DB.table("shop_orders")
            .whereSub("amount", ">", DB.table("shop_orders").selectRaw("avg(amount)"))
            .pluck(BigDecimal.class, "amount");
        assertThat(aboveAvg).containsExactly(new BigDecimal("100"));

        // selectSub + fromSub
        Query inner = DB.table("shop_customers")
            .select("name")
            .selectSub("order_count", DB.table("shop_orders")
                .selectRaw("count(*)")
                .whereColumn("shop_orders.customer_id", "=", "shop_customers.id"));
        List<String> highVolume = DB.fromSub(inner, "summary")
            .whereGe("order_count", 2)
            .pluck(String.class, "name");
        assertThat(highVolume).containsExactly("Alice");

        // union and unionAll + count
        Query q1 = DB.table("shop_customers").select("name").whereEq("name", "Alice");
        Query q2 = DB.table("shop_customers").select("name").whereEq("name", "Carol");
        Query q3 = DB.table("shop_customers").select("name").whereEq("name", "Alice");
        assertThat(q1.union(q2).orderBy("name").pluck(String.class, "name"))
            .containsExactly("Alice", "Carol");
        Query allUnion = DB.table("shop_customers").select("name").whereEq("name", "Alice")
            .unionAll(q3);
        assertThat(allUnion.count()).isEqualTo(2);

        // inOrderOf
        List<String> customOrder = Models.query(ShopCustomer.class)
            .inOrderOf(ShopCustomer_.NAME, List.of("Carol", "Alice", "Bob"))
            .pluck(ShopCustomer_.name);
        assertThat(customOrder).containsExactly("Carol", "Alice", "Bob");

        // Locks compile cleanly on SQLite (no-op) and Postgres SQL syntax
        assertThat(DB.table("shop_customers").lockForUpdateSkipLocked().toSql().sql())
            .doesNotContain("skip locked");
        Database pgDb = Database.open(new NoopSqlExecutor(), Dialect.POSTGRES, new MutableClock(START));
        assertThat(pgDb.table("shop_customers").lockForUpdateSkipLocked().toSql().sql())
            .endsWith(" for update skip locked");
        assertThat(pgDb.table("shop_customers").lockForUpdateNoWait().toSql().sql())
            .endsWith(" for update nowait");
        assertThat(pgDb.table("shop_customers").sharedLockSkipLocked().toSql().sql())
            .endsWith(" for share skip locked");
        assertThat(pgDb.table("shop_customers").sharedLockNoWait().toSql().sql())
            .endsWith(" for share nowait");
        return null;
      });
    }
  }

  @Test
  void existenceFiltersAndRelatedAggregatesRespectSoftDeletes(@TempDir Path dir) throws Exception {
    try (Application app = openApp(dir, Map.of())) {
      app.call(() -> {
        ShopCustomer alice = Models.create(ShopCustomer.class, Values.of(ShopCustomer_.NAME, "Alice"));
        ShopCustomer bob = Models.create(ShopCustomer.class, Values.of(ShopCustomer_.NAME, "Bob"));
        ShopCustomer carol = Models.create(ShopCustomer.class, Values.of(ShopCustomer_.NAME, "Carol"));

        Models.create(ShopOrder.class, Values.of(
            ShopOrder_.CUSTOMER_ID, alice.id(), ShopOrder_.STATUS, "paid", ShopOrder_.AMOUNT, new BigDecimal("10.00")));
        Models.create(ShopOrder.class, Values.of(
            ShopOrder_.CUSTOMER_ID, alice.id(), ShopOrder_.STATUS, "paid", ShopOrder_.AMOUNT, new BigDecimal("30.00")));
        ShopOrder trashed = Models.create(ShopOrder.class, Values.of(
            ShopOrder_.CUSTOMER_ID, alice.id(), ShopOrder_.STATUS, "paid", ShopOrder_.AMOUNT, new BigDecimal("900.00")));
        Models.delete(trashed);

        ShopOrder bobOrder = Models.create(ShopOrder.class, Values.of(
            ShopOrder_.CUSTOMER_ID, bob.id(), ShopOrder_.STATUS, "pending", ShopOrder_.AMOUNT, new BigDecimal("50.00")));

        // has / doesntHave / has with count
        assertThat(Models.query(ShopCustomer.class).has("orders").orderBy(ShopCustomer_.NAME).pluck(ShopCustomer_.name))
            .containsExactly("Alice", "Bob");
        assertThat(Models.query(ShopCustomer.class).doesntHave("orders").pluck(ShopCustomer_.name))
            .containsExactly("Carol");
        assertThat(Models.query(ShopCustomer.class).has("orders", ">=", 2).pluck(ShopCustomer_.name))
            .containsExactly("Alice"); // trashed order excluded so Alice has exactly 2

        // whereHas / whereDoesntHave / whereRelation
        assertThat(Models.query(ShopCustomer.class)
            .whereRelation("orders", ShopOrder_.STATUS, "paid")
            .pluck(ShopCustomer_.name))
            .containsExactly("Alice");
        assertThat(Models.query(ShopCustomer.class)
            .whereDoesntHave("orders", q -> q.whereEq(ShopOrder_.STATUS, "paid"))
            .orderBy(ShopCustomer_.NAME)
            .pluck(ShopCustomer_.name))
            .containsExactly("Bob", "Carol");

        // Related aggregates: withSum, withAvg, withMin, withMax, withExists
        List<ShopCustomer> loaded = Models.query(ShopCustomer.class)
            .withSum("orders", ShopOrder_.AMOUNT)
            .withAvg("orders", ShopOrder_.AMOUNT)
            .withMin("orders", ShopOrder_.AMOUNT)
            .withMax("orders", ShopOrder_.AMOUNT)
            .withExists("orders")
            .orderBy(ShopCustomer_.NAME)
            .get();
        ShopCustomer a = loaded.get(0);
        ShopCustomer b = loaded.get(1);
        ShopCustomer c = loaded.get(2);
        assertThat(a.ordersSumAmount()).isEqualByComparingTo("40");
        assertThat(a.ordersAvgAmount()).isEqualTo(20.0);
        assertThat(a.ordersMinAmount()).isEqualByComparingTo("10");
        assertThat(a.ordersMaxAmount()).isEqualByComparingTo("30");
        assertThat(a.ordersExists()).isTrue();

        assertThat(b.ordersSumAmount()).isEqualByComparingTo("50");
        assertThat(b.ordersExists()).isTrue();
        assertThat(c.ordersSumAmount()).isNull();
        assertThat(c.ordersExists()).isFalse();

        // JSON includes loaded aggregates and omits unloaded ones
        String json = Json.string(a);
        assertThat(json)
            .contains("\"orders_sum_amount\"")
            .contains("\"orders_exists\":true");

        // Verify BelongsTo whereRelation works too
        assertThat(Models.query(ShopOrder.class)
            .whereRelation("customer", ShopCustomer_.NAME, "Bob")
            .pluck(ShopOrder_.id))
            .containsExactly(bobOrder.id());
        return null;
      });
    }
  }

  @Test
  void jsonColumnsAndTimePrecision(@TempDir Path dir) throws Exception {
    try (Application app = openApp(dir, Map.of("DB_TIME_PRECISION", "seconds"))) {
      app.call(() -> {
        OrderMetadata meta = new OrderMetadata("gold", true);
        ShopCustomer created = Models.create(ShopCustomer.class, Values.of(
            ShopCustomer_.NAME, "Dana",
            ShopCustomer_.PROFILE, meta,
            ShopCustomer_.BADGES, List.of("early", "vip"),
            ShopCustomer_.ATTRS, Map.of("region", "eu", "lang", "en")));

        // DB_TIME_PRECISION=seconds truncates timestamps to whole seconds
        assertThat(created.createdAt()).isEqualTo(Instant.parse("2026-12-13T10:15:30Z"));
        assertThat(created.updatedAt()).isEqualTo(Instant.parse("2026-12-13T10:15:30Z"));

        ShopCustomer found = Models.find(ShopCustomer.class, created.id());
        assertThat(found.profile()).isEqualTo(meta);
        assertThat(found.badges()).containsExactly("early", "vip");
        assertThat(found.attrs()).containsEntry("region", "eu").containsEntry("lang", "en");

        ShopCustomer updated = Models.update(found, Values.of(
            ShopCustomer_.PROFILE, new OrderMetadata("platinum", false),
            ShopCustomer_.BADGES, List.of("founder")));
        ShopCustomer reloaded = Models.find(ShopCustomer.class, updated.id());
        assertThat(reloaded.profile()).isEqualTo(new OrderMetadata("platinum", false));
        assertThat(reloaded.badges()).containsExactly("founder");

        assertThat(DatabaseConfig.of("sqlite:test.db").timePrecision()).isEqualTo(TimePrecision.MICROS);
        return null;
      });
    }
  }
}
