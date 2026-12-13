package io.belac.larajava.database.vertx;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.belac.larajava.concurrent.Threads;
import io.belac.larajava.config.Env;
import io.belac.larajava.database.DB;
import io.belac.larajava.database.Database;
import io.belac.larajava.database.DatabaseConfig;
import io.belac.larajava.database.DatabaseFailure;
import io.belac.larajava.database.QueryException;
import io.belac.larajava.database.Row;
import io.belac.larajava.database.Values;
import io.belac.larajava.database.migrations.Migration;
import io.belac.larajava.database.migrations.Migrator;
import io.belac.larajava.database.model.Models;
import io.belac.larajava.database.pagination.Page;
import io.belac.larajava.database.pagination.Paginator;
import io.belac.larajava.database.schema.Schema;
import io.belac.larajava.foundation.Application;
import io.belac.larajava.foundation.Tasks;
import io.belac.larajava.testing.MutableClock;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/// Live PostgreSQL 18 parity suite running the exact same schema, migration, raw query, type
/// round-trip, `@Model` ORM, transaction/savepoint, error-classification, and virtual-thread
/// concurrency tests against BOTH `VertxDatabase` and `Database` (JDBC/HikariCP).
final class VertxPostgresParityTest {

  private static @Nullable EphemeralPostgres pg;

  @BeforeAll
  static void startPostgres() {
    pg = EphemeralPostgres.startIfAvailable();
  }

  @AfterAll
  static void stopPostgres() {
    if (pg != null) {
      pg.close();
    }
  }

  static Stream<Arguments> backends() {
    return Stream.of(
        Arguments.of("vertx", true),
        Arguments.of("jdbc", false));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("backends")
  void schemaMigrationsModelsTransactionsAndErrorsMatchAcrossBackends(String name, boolean useVertx)
      throws Exception {
    Assumptions.assumeTrue(pg != null, "PostgreSQL/Docker not available");
    MutableClock clock = new MutableClock(Instant.parse("2026-12-12T10:30:00Z"));
    Env env = Env.of(Map.of(
        "APP_ENV", "testing",
        "DATABASE_URL", pg.url()));

    try (Application app = Application.configure(env)
        .withClock(clock)
        .withServices(Database.KEY, useVertx ? VertxDatabase::boot : Database::boot)
        .build()) {
      app.call(() -> {
        Schema.dropAllTables();

        // 1. Migrations + Schema introspection
        List<Migration> migrations = List.of(
            Migration.of("2026_12_12_000001_create_pg_users_table", () ->
                Schema.create("pg_users", table -> {
                  table.id();
                  table.string("name");
                  table.string("email").unique();
                  table.timestamps();
                })),
            Migration.of("2026_12_12_000002_create_pg_articles_table", () ->
                Schema.create("pg_articles", table -> {
                  table.id();
                  table.foreignId("pg_user_id").constrained("pg_users").cascadeOnDelete();
                  table.string("title");
                  table.text("body");
                  table.timestamp("published_at").nullable();
                  table.timestamps();
                })),
            Migration.of("2026_12_12_000003_create_pg_typed_table", () ->
                Schema.create("pg_typed", table -> {
                  table.id();
                  table.integer("count_val");
                  table.doubleColumn("ratio_val");
                  table.decimal("amount_val", 12, 2);
                  table.bool("active_val");
                  table.string("label_val");
                  table.timestamp("created_at");
                  table.date("birth_date");
                  table.dateTime("local_ts");
                  table.time("alarm_time");
                  table.uuid("external_id");
                  table.binary("payload");
                  table.enumeration("status", "DRAFT", "PUBLISHED");
                  table.string("note").nullable();
                })));

        new Migrator(Database.KEY.get(), migrations).migrate();
        assertThat(Schema.hasTable("pg_users")).isTrue();
        assertThat(Schema.hasTable("pg_articles")).isTrue();
        assertThat(Schema.hasTable("pg_typed")).isTrue();
        assertThat(Schema.columns("pg_users")).extracting("name").contains("id", "name", "email");

        // 2. All SQL types round-trip (Numeric, bytea, UUID, Instant, LocalDate/Time, Enum, null)
        UUID extId = UUID.fromString("01900000-0000-7000-8000-000000000042");
        byte[] payload = "larajava-vertx".getBytes(StandardCharsets.UTF_8);
        Instant ts = Instant.parse("2026-12-12T10:30:00.123456Z");
        long typedId = DB.selectOne(
            Long.class,
            "insert into pg_typed (count_val, ratio_val, amount_val, active_val, label_val, "
                + "created_at, birth_date, local_ts, alarm_time, external_id, payload, status, note) "
                + "values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) returning id",
            7,
            3.25d,
            new BigDecimal("199.95"),
            true,
            "ok",
            ts,
            LocalDate.of(1999, 7, 20),
            LocalDateTime.of(2026, 12, 12, 10, 30, 0),
            LocalTime.of(8, 15, 30),
            extId,
            payload,
            PgStatus.PUBLISHED,
            null);

        PgTypedRow typed = DB.selectOne(PgTypedRow.class, "select * from pg_typed where id = ?", typedId);
        assertThat(typed.countVal()).isEqualTo(7);
        assertThat(typed.ratioVal()).isEqualTo(3.25d);
        assertThat(typed.amountVal()).isEqualByComparingTo("199.95");
        assertThat(typed.activeVal()).isTrue();
        assertThat(typed.labelVal()).isEqualTo("ok");
        assertThat(typed.createdAt()).isEqualTo(ts);
        assertThat(typed.birthDate()).isEqualTo(LocalDate.of(1999, 7, 20));
        assertThat(typed.localTs()).isEqualTo(LocalDateTime.of(2026, 12, 12, 10, 30, 0));
        assertThat(typed.alarmTime()).isEqualTo(LocalTime.of(8, 15, 30));
        assertThat(typed.externalId()).isEqualTo(extId);
        assertThat(typed.payload()).isEqualTo(payload);
        assertThat(typed.status()).isEqualTo(PgStatus.PUBLISHED);
        assertThat(typed.note()).isNull();

        // Row.detach() and selectEach
        List<Row> detached = new ArrayList<>();
        DB.selectEach(r -> detached.add(r.detach()), "select id, amount_val, payload from pg_typed where id = ?", typedId);
        assertThat(detached).hasSize(1);
        assertThat(detached.getFirst().decimal("amount_val")).isEqualByComparingTo("199.95");
        assertThat(detached.getFirst().bytes("payload")).isEqualTo(payload);

        // 3. Models CRUD, typed predicates, eager loading, pagination, DB.in
        PgUser ada = Models.create(PgUser.class, Values.of(
            PgUser_.NAME, "Ada",
            PgUser_.EMAIL, "ada@example.com"));
        PgUser grace = Models.create(PgUser.class, Values.of(
            PgUser_.NAME, "Grace",
            PgUser_.EMAIL, "grace@example.com"));

        Models.create(PgArticle.class, Values.of(
            PgArticle_.PG_USER_ID, ada.id(),
            PgArticle_.TITLE, "First",
            PgArticle_.BODY, "Hello",
            PgArticle_.PUBLISHED_AT, ts));
        Models.create(PgArticle.class, Values.of(
            PgArticle_.PG_USER_ID, ada.id(),
            PgArticle_.TITLE, "Second",
            PgArticle_.BODY, "World"));

        PgUser loaded = Models.query(PgUser.class)
            .where(PgUser_.email.eq("ada@example.com"))
            .with("pgArticles")
            .first();
        assertThat(loaded.pgArticles()).hasSize(2);

        Paginator<PgArticle> page = Models.query(PgArticle.class)
            .where(PgArticle_.pgUserId.eq(ada.id()))
            .orderBy(PgArticle_.id.asc())
            .with("pgUser")
            .paginate(Page.of(1, 1));
        assertThat(page.total()).isEqualTo(2);
        assertThat(page.items()).hasSize(1);
        assertThat(page.items().getFirst().pgUser()).isNotNull();
        assertThat(page.items().getFirst().pgUser().name()).isEqualTo("Ada");

        List<String> names = DB.select(
            String.class,
            "select name from pg_users where id in (?) order by id",
            DB.in(List.of(ada.id(), grace.id())));
        assertThat(names).containsExactly("Ada", "Grace");

        // whereIn with whole numbers binds one array (`= any(?::bigint[])`); other values
        // keep one placeholder each. Both must find the same rows on either backend.
        assertThat(Models.query(PgUser.class)
                .whereIn("id", List.of(ada.id(), grace.id())).orderBy("id").get())
            .extracting(PgUser::name).containsExactly("Ada", "Grace");
        assertThat(Models.query(PgUser.class)
                .whereIn("id", List.of(Math.toIntExact(grace.id()))).get())
            .extracting(PgUser::name).containsExactly("Grace");
        assertThat(Models.query(PgUser.class).whereNotIn("id", List.of(ada.id())).get())
            .extracting(PgUser::name).containsExactly("Grace");
        assertThat(Models.query(PgUser.class)
                .whereIn("name", List.of("Ada", "Grace")).orderBy("id").get())
            .extracting(PgUser::name).containsExactly("Ada", "Grace");
        assertThat(Models.query(PgArticle.class)
                .whereIn("pg_user_id", List.of(ada.id(), grace.id())).get())
            .hasSize(2);

        // 4. Transactions, nested savepoints, rollback, afterCommit
        AtomicInteger hooksFired = new AtomicInteger();
        DB.transaction(() -> {
          DB.afterCommit(hooksFired::incrementAndGet);
          Models.create(PgUser.class, Values.of(PgUser_.NAME, "Outer", PgUser_.EMAIL, "outer@example.com"));
          try {
            DB.transaction(() -> {
              DB.afterCommit(hooksFired::incrementAndGet);
              Models.create(PgUser.class, Values.of(PgUser_.NAME, "Inner", PgUser_.EMAIL, "inner@example.com"));
              throw new IllegalStateException("rollback inner savepoint");
            });
          } catch (IllegalStateException expected) {
            // inner savepoint rolled back; outer should commit
          }
        });
        assertThat(hooksFired.get()).isEqualTo(1);
        assertThat(Models.query(PgUser.class).where(PgUser_.email.eq("outer@example.com")).exists()).isTrue();
        assertThat(Models.query(PgUser.class).where(PgUser_.email.eq("inner@example.com")).exists()).isFalse();

        // 5. Error classification (UNIQUE_VIOLATION, FOREIGN_KEY_VIOLATION, CHECK_VIOLATION)
        assertThatThrownBy(() -> Models.create(PgUser.class, Values.of(
            PgUser_.NAME, "Dup", PgUser_.EMAIL, "ada@example.com")))
            .isInstanceOf(QueryException.class)
            .extracting(e -> ((QueryException) e).failure())
            .isEqualTo(DatabaseFailure.UNIQUE_VIOLATION);

        assertThatThrownBy(() -> Models.create(PgArticle.class, Values.of(
            PgArticle_.PG_USER_ID, 999_999L, PgArticle_.TITLE, "Bad", PgArticle_.BODY, "FK")))
            .isInstanceOf(QueryException.class)
            .extracting(e -> ((QueryException) e).failure())
            .isEqualTo(DatabaseFailure.FOREIGN_KEY_VIOLATION);

        assertThatThrownBy(() -> DB.exec(
            "update pg_typed set status = ? where id = ?", "INVALID", typedId))
            .isInstanceOf(QueryException.class)
            .extracting(e -> ((QueryException) e).failure())
            .isEqualTo(DatabaseFailure.CHECK_VIOLATION);

        // 6. Multi-statement unprepared script
        DB.unprepared("create table pg_script_a (id int); create table pg_script_b (id int);");
        assertThat(Schema.hasTable("pg_script_a")).isTrue();
        assertThat(Schema.hasTable("pg_script_b")).isTrue();

        // 7. Concurrent virtual-thread workload (64 virtual threads hammering the pool)
        List<Callable<Long>> tasks = new ArrayList<>(64);
        for (int i = 0; i < 64; i++) {
          long targetId = ada.id();
          tasks.add(() -> DB.selectOne(Long.class, "select id from pg_users where id = ?", targetId));
        }
        List<Long> results = Tasks.all(tasks);
        assertThat(results).hasSize(64).containsOnly(ada.id());

        return null;
      });
    }
  }

  @Test
  void closedVertxDatabaseFailsWithConnectionFailure() {
    Assumptions.assumeTrue(pg != null, "PostgreSQL/Docker not available");
    Threads threads = Threads.create(2);
    Database db = VertxDatabase.open(DatabaseConfig.of(pg.url()), threads, java.time.InstantSource.system());
    try {
      assertThat(db.selectOne(Integer.class, "select 1")).isEqualTo(1);
      db.close();
      assertThat(db.isClosed()).isTrue();
      assertThatThrownBy(() -> db.selectOne(Integer.class, "select 1"))
          .isInstanceOf(QueryException.class)
          .extracting(e -> ((QueryException) e).failure())
          .isEqualTo(DatabaseFailure.CONNECTION_FAILURE);
    } finally {
      threads.close();
    }
  }

  @Test
  void sharedVertxInstanceRemainsOpenAfterDatabaseClose() throws Exception {
    Assumptions.assumeTrue(pg != null, "PostgreSQL/Docker not available");
    io.vertx.core.Vertx shared = io.vertx.core.Vertx.vertx(
        new io.vertx.core.VertxOptions()
            .setEventLoopPoolSize(1)
            .setWorkerPoolSize(1)
            .setInternalBlockingPoolSize(1));
    try {
      Env env = Env.of(Map.of("APP_ENV", "testing", "DATABASE_URL", pg.url()));
      try (Application app = Application.configure(env)
          .withServices(Database.KEY, VertxDatabase.boot(shared))
          .build()) {
        int one = app.call(() -> DB.selectOne(Integer.class, "select 1"));
        assertThat(one).isEqualTo(1);
      }
      // Shared Vertx must still be usable after Application/Database closed.
      try (Database second = VertxDatabase.open(
          DatabaseConfig.of(pg.url()), shared, java.time.InstantSource.system())) {
        assertThat(second.selectOne(Integer.class, "select 2")).isEqualTo(2);
      }
    } finally {
      shared.close().toCompletionStage().toCompletableFuture().get();
    }
  }
}
