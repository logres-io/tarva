package dev.tarva.database.model;

import static org.assertj.core.api.Assertions.assertThat;

import dev.tarva.concurrent.Threads;
import dev.tarva.database.DB;
import dev.tarva.database.Database;
import dev.tarva.database.DatabaseConfig;
import dev.tarva.database.Row;
import dev.tarva.database.Values;
import dev.tarva.database.schema.Schema;
import dev.tarva.support.Str;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Instant;
import java.time.InstantSource;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class EloquentDepthIITest {

  @Test
  void ulidKeysMorphRelationsThroughOfManyAssociateAndLimitPer(@TempDir Path dir) {
    InstantSource clock = InstantSource.fixed(Instant.parse("2026-12-13T10:00:00Z"));
    try (Threads threads = Threads.create(1);
        Database db =
            Database.open(DatabaseConfig.of("sqlite:" + dir.resolve("eloq2.db")), threads, clock)) {
      DB.using(
          db,
          () -> {
            Schema.create(
                "ulid_items",
                t -> {
                  t.ulid("id").primary();
                  t.string("label");
                });
            Schema.create(
                "shop_customers",
                t -> {
                  t.id();
                  t.string("name");
                  t.json("metadata").nullable();
                  t.timestamps();
                });
            Schema.create(
                "shop_orders",
                t -> {
                  t.id();
                  t.bigInteger("customer_id");
                  t.string("status");
                  t.decimal("amount", 10, 2);
                  t.timestamp("deleted_at").nullable();
                });
            Schema.create(
                "morph_comments",
                t -> {
                  t.id();
                  t.morphs("commentable");
                  t.string("body");
                });

            // 1. ULID primary key auto-generation
            UlidItem item = Models.create(UlidItem.class, Values.of(UlidItem_.LABEL, "Alpha"));
            assertThat(Str.isUlid(item.id())).isTrue();
            assertThat(Models.find(UlidItem.class, item.id()).label()).isEqualTo("Alpha");

            // 2. related(), createRelated(), latestOfMany(), oldestOfMany(), associate()
            ShopCustomer cust =
                Models.create(ShopCustomer.class, Values.of(ShopCustomer_.NAME, "Alice"));
            ShopOrder o1 =
                Models.createRelated(
                    cust,
                    "orders",
                    ShopOrder.class,
                    Values.of(ShopOrder_.AMOUNT, new BigDecimal("10.00"), ShopOrder_.STATUS, "paid"));
            ShopOrder o2 =
                Models.createRelated(
                    cust,
                    "orders",
                    ShopOrder.class,
                    Values.of(ShopOrder_.AMOUNT, new BigDecimal("50.00"), ShopOrder_.STATUS, "paid"));
            assertThat(Models.related(cust, "orders", ShopOrder.class).count()).isEqualTo(2L);
            assertThat(
                    Models.latestOfMany(
                            cust, ShopOrder.class, ShopOrder_.CUSTOMER_ID, ShopOrder_.AMOUNT)
                        .id())
                .isEqualTo(o2.id());
            assertThat(
                    Models.oldestOfMany(
                            cust, ShopOrder.class, ShopOrder_.CUSTOMER_ID, ShopOrder_.AMOUNT)
                        .id())
                .isEqualTo(o1.id());

            // 3. Polymorphic morphMany, morphOne, createMorph, morphTo
            MorphMap morphs = MorphMap.of(Map.of("order", ShopOrder.class));
            MorphComment c1 =
                Models.createMorph(
                    o1, MorphComment.class, "commentable", morphs, Values.of(MorphComment_.BODY, "Great"));
            Models.createMorph(
                o1, MorphComment.class, "commentable", morphs, Values.of(MorphComment_.BODY, "Fast"));
            assertThat(Models.morphMany(o1, MorphComment.class, "commentable", morphs).count())
                .isEqualTo(2L);
            assertThat(Models.morphOne(o1, MorphComment.class, "commentable", morphs).body())
                .isEqualTo("Great");
            assertThat(Models.morphTo(c1, "commentable", morphs))
                .isInstanceOfSatisfying(ShopOrder.class, found -> assertThat(found.id()).isEqualTo(o1.id()));

            // 4. associate() & limitPer window function
            ShopCustomer bob =
                Models.create(ShopCustomer.class, Values.of(ShopCustomer_.NAME, "Bob"));
            ShopOrder moved = Models.associate(o1, "customer", bob);
            assertThat(moved.customerId()).isEqualTo(bob.id());
            Models.createRelated(
                bob,
                "orders",
                ShopOrder.class,
                Values.of(ShopOrder_.AMOUNT, new BigDecimal("90.00"), ShopOrder_.STATUS, "paid"));

            List<Row> top1PerCustomer =
                db.table("shop_orders")
                    .select("customer_id", "amount")
                    .limitPer("customer_id", 1, "amount", true)
                    .orderBy("customer_id")
                    .get(Row.class);
            assertThat(top1PerCustomer).hasSize(2);
            assertThat(top1PerCustomer.get(0).doubleValue("amount")).isEqualTo(50.0);
            assertThat(top1PerCustomer.get(1).doubleValue("amount")).isEqualTo(90.0);

            // 5. Empty-result regression checks for morphOne, morphTo, latestOfMany, oldestOfMany
            ShopCustomer emptyCustomer =
                Models.create(ShopCustomer.class, Values.of(ShopCustomer_.NAME, "NoOrders"));
            assertThat(
                    Models.latestOfMany(
                        emptyCustomer, ShopOrder.class, ShopOrder_.CUSTOMER_ID, ShopOrder_.AMOUNT))
                .isNull();
            assertThat(
                    Models.oldestOfMany(
                        emptyCustomer, ShopOrder.class, ShopOrder_.CUSTOMER_ID, ShopOrder_.AMOUNT))
                .isNull();
            assertThat(Models.morphOne(o2, MorphComment.class, "commentable", morphs)).isNull();

            Models.query(ShopOrder.class).whereEq(ShopOrder_.ID, o1.id()).forceDelete();
            assertThat(Models.morphTo(c1, "commentable", morphs)).isNull();
          });
    }
  }

  @Test
  void hasOneThroughReturnsNullWhenEmptyAndModelWhenPresent() throws Exception {
    try (ModelTestDb t = ModelTestDb.open()) {
      t.run(() -> {
        Blog.seed();
        User ada = Models.find(User.class, 1L);
        User cy = Models.find(User.class, 3L);

        Comment found = Models.hasOneThrough(ada, Comment.class, Post.class, "user_id", "post_id");
        assertThat(found).isNotNull();
        assertThat(found.postId()).isEqualTo(1L);

        Comment missing = Models.hasOneThrough(cy, Comment.class, Post.class, "user_id", "post_id");
        assertThat(missing).isNull();
      });
    }
  }
}
