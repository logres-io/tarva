package dev.tarva.database.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.tarva.concurrent.Threads;
import dev.tarva.database.DB;
import dev.tarva.database.Database;
import dev.tarva.database.DatabaseConfig;
import dev.tarva.database.NotFoundException;
import dev.tarva.database.Values;
import dev.tarva.database.pagination.Page;
import dev.tarva.database.query.Query;
import dev.tarva.database.schema.Schema;
import java.nio.file.Path;
import java.time.Instant;
import java.time.InstantSource;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class GlobalScopesAndQueryParityTest {

  @Test
  void modelQueryForwardsJsonFullTextExistsAndSubqueryPredicates(@TempDir Path dir) {
    InstantSource clock = InstantSource.fixed(Instant.parse("2026-12-16T10:00:00Z"));
    try (Threads threads = Threads.create(1);
        Database db =
            Database.open(
                DatabaseConfig.of("sqlite:" + dir.resolve("query-parity.db")), threads, clock)) {
      DB.using(
          db,
          () -> {
            Schema.create(
                "shop_customers",
                t -> {
                  t.id();
                  t.string("name");
                  t.json("profile").nullable();
                  t.json("badges").nullable();
                  t.json("attrs").nullable();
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

            // Insert customers with JSON array values in badges
            db.table("shop_customers")
                .insert(
                    Values.of(
                        "id", 1,
                        "name", "Ada Lovelace",
                        "badges", "[\"vip\",\"beta\"]",
                        "created_at", clock.instant(),
                        "updated_at", clock.instant()),
                    Values.of(
                        "id", 2,
                        "name", "Grace Hopper",
                        "badges", "[\"standard\"]",
                        "created_at", clock.instant(),
                        "updated_at", clock.instant()),
                    Values.of(
                        "id", 3,
                        "name", "Alan Turing",
                        "badges", "[\"vip\",\"early\",\"pro\"]",
                        "created_at", clock.instant(),
                        "updated_at", clock.instant()));
            db.table("shop_orders")
                .insert(
                    Values.of("id", 10, "customer_id", 1, "status", "paid", "amount", 100),
                    Values.of("id", 11, "customer_id", 1, "status", "paid", "amount", 250),
                    Values.of("id", 12, "customer_id", 2, "status", "pending", "amount", 50));

            // whereJsonContains & whereJsonLength
            List<ShopCustomer> vips =
                Models.query(ShopCustomer.class)
                    .whereJsonContains("badges", "vip")
                    .orderBy("id")
                    .get();
            assertThat(vips).extracting(ShopCustomer::name).containsExactly("Ada Lovelace", "Alan Turing");

            List<ShopCustomer> threeTags =
                Models.query(ShopCustomer.class)
                    .whereJsonLength("badges", ">=", 3)
                    .get();
            assertThat(threeTags).extracting(ShopCustomer::name).containsExactly("Alan Turing");

            // whereFullText
            List<ShopCustomer> hopper =
                Models.query(ShopCustomer.class)
                    .whereFullText(List.of("name"), "HOPPER")
                    .get();
            assertThat(hopper).extracting(ShopCustomer::id).containsExactly(2L);

            // whereExists & whereNotExists
            Query hasPaidOrder =
                DB.table("shop_orders")
                    .selectRaw("1")
                    .whereColumn("shop_orders.customer_id", "=", "shop_customers.id")
                    .whereEq("status", "paid");
            List<ShopCustomer> withPaid =
                Models.query(ShopCustomer.class).whereExists(hasPaidOrder).get();
            assertThat(withPaid).extracting(ShopCustomer::id).containsExactly(1L);

            Query hasAnyOrder =
                DB.table("shop_orders")
                    .selectRaw("1")
                    .whereColumn("shop_orders.customer_id", "=", "shop_customers.id");
            List<ShopCustomer> withoutOrders =
                Models.query(ShopCustomer.class).whereNotExists(hasAnyOrder).get();
            assertThat(withoutOrders).extracting(ShopCustomer::id).containsExactly(3L);

            // whereSub (scalar subquery)
            Query maxCustomerWithOrder =
                DB.table("shop_orders").selectRaw("max(customer_id)");
            List<ShopCustomer> maxCust =
                Models.query(ShopCustomer.class)
                    .whereSub("id", "=", maxCustomerWithOrder)
                    .get();
            assertThat(maxCust).extracting(ShopCustomer::id).containsExactly(2L);

            // Unknown column is still rejected before SQL runs
            assertThatThrownBy(
                    () -> Models.query(ShopCustomer.class).whereJsonContains("nonexistent", "x"))
                .isInstanceOf(IllegalArgumentException.class);
          });
    }
  }

  @Test
  void globalScopesApplyRemoveBypassAndDoNotInterfereWithSoftDeletes(@TempDir Path dir) {
    Instant t0 = Instant.parse("2026-12-16T10:00:00Z");
    InstantSource clock = InstantSource.fixed(t0);
    try (Threads threads = Threads.create(1);
        Database db =
            Database.open(
                DatabaseConfig.of("sqlite:" + dir.resolve("global-scopes.db")), threads, clock)) {
      DB.using(
          db,
          () -> {
            Schema.create(
                "soft_articles",
                t -> {
                  t.id();
                  t.string("title");
                  t.timestamp("deleted_at").nullable();
                  t.timestamp("created_at");
                  t.timestamp("updated_at");
                });

            SoftArticle a1 =
                Models.create(SoftArticle.class, Values.of(SoftArticle_.TITLE, "pub: Alpha"));
            SoftArticle a2 =
                Models.create(SoftArticle.class, Values.of(SoftArticle_.TITLE, "draft: Beta"));
            SoftArticle a3 =
                Models.create(SoftArticle.class, Values.of(SoftArticle_.TITLE, "pub: Archived"));
            Models.delete(a3); // soft-delete a3

            // Register two named global scopes
            Models.addGlobalScope(
                SoftArticle.class, "published", q -> q.whereLike(SoftArticle_.TITLE, "pub:%"));
            Models.addGlobalScope(
                SoftArticle.class,
                "noArchived",
                q -> q.whereNotLike(SoftArticle_.TITLE, "%Archived%"));

            // Default query applies both global scopes AND @SoftDeletes
            assertThat(Models.query(SoftArticle.class).get())
                .extracting(SoftArticle::id)
                .containsExactly(a1.id());
            assertThat(Models.query(SoftArticle.class).count()).isEqualTo(1L);
            assertThat(Models.query(SoftArticle.class).paginate(Page.of(1, 10)).total())
                .isEqualTo(1L);

            // Models.find honors global scopes too
            assertThat(Models.find(SoftArticle.class, a1.id()).title()).isEqualTo("pub: Alpha");
            assertThatThrownBy(() -> Models.find(SoftArticle.class, a2.id()))
                .isInstanceOf(NotFoundException.class);

            // withoutGlobalScope removes only the named scope while keeping others & @SoftDeletes
            assertThat(
                    Models.query(SoftArticle.class)
                        .withoutGlobalScope("published")
                        .orderBy(SoftArticle_.ID)
                        .get())
                .extracting(SoftArticle::id)
                .containsExactly(a1.id(), a2.id());

            // withoutGlobalScopes removes all custom global scopes, yet @SoftDeletes STILL hides a3!
            assertThat(
                    Models.query(SoftArticle.class)
                        .withoutGlobalScopes()
                        .orderBy(SoftArticle_.ID)
                        .get())
                .extracting(SoftArticle::id)
                .containsExactly(a1.id(), a2.id());

            // Combining withTrashed() + withoutGlobalScopes() sees all 3 rows including soft-deleted a3
            assertThat(
                    Models.query(SoftArticle.class)
                        .withTrashed()
                        .withoutGlobalScopes()
                        .orderBy(SoftArticle_.ID)
                        .get())
                .extracting(SoftArticle::id)
                .containsExactly(a1.id(), a2.id(), a3.id());

            // Combining onlyTrashed() + withoutGlobalScope("noArchived") keeps "published" active
            assertThat(
                    Models.query(SoftArticle.class)
                        .onlyTrashed()
                        .withoutGlobalScope("noArchived")
                        .get())
                .extracting(SoftArticle::id)
                .containsExactly(a3.id());

            // Calling toSql() inside a global scope does not cause infinite recursion
            Models.addGlobalScope(
                SoftArticle.class,
                "inspectable",
                q -> {
                  assertThat(q.toSql().sql()).contains("soft_articles");
                  return q;
                });
            assertThat(Models.query(SoftArticle.class).count()).isEqualTo(1L);

            // removeGlobalScope & clearGlobalScopes
            assertThat(Models.removeGlobalScope(SoftArticle.class, "inspectable")).isTrue();
            assertThat(Models.removeGlobalScope(SoftArticle.class, "missing")).isFalse();
            Models.clearGlobalScopes(SoftArticle.class);

            assertThat(Models.query(SoftArticle.class).orderBy(SoftArticle_.ID).get())
                .extracting(SoftArticle::id)
                .containsExactly(a1.id(), a2.id());
          });
    }
  }
}
