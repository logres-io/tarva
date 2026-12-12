package io.belac.larajava.database.schema;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.belac.larajava.database.DB;
import io.belac.larajava.database.DatabaseFailure;
import io.belac.larajava.database.QueryException;
import io.belac.larajava.database.Row;
import io.belac.larajava.database.TestDatabase;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/// The schema builder on a real SQLite database.
class SchemaTest {

  private TestDatabase test;

  @BeforeEach
  void open() {
    test = TestDatabase.open();
  }

  @AfterEach
  void close() {
    test.close();
  }

  private static List<String> indexNames(String table) {
    return DB.select(String.class,
        "select name from sqlite_master where type = 'index' and tbl_name = ?"
            + " and name not like 'sqlite!_%' escape '!' order by name", table);
  }

  private static QueryException failure(ThrowingCallable c) {
    return (QueryException) assertThatThrownBy(c).isInstanceOf(QueryException.class)
        .actual();
  }

  @Test
  void createsATableAndStoresEveryKindOfValue() throws Exception {
    test.run(() -> {
      Schema.create("things", t -> {
        t.id();
        t.string("name");
        t.text("body").nullable();
        t.integer("count");
        t.bigInteger("big");
        t.bool("flag");
        t.decimal("price", 8, 2);
        t.json("data");
        t.date("day");
        t.timestamp("at");
        t.uuid("ref");
        t.binary("blob");
        t.enumeration("mood", "happy", "sad");
        t.floatColumn("ratio");
      });
      UUID ref = UUID.randomUUID();
      Instant at = Instant.parse("2026-12-11T09:30:00Z");
      long id = DB.exec("insert into things (name, count, big, flag, price, data, day, at, ref,"
          + " blob, mood, ratio) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
          "Ada", 3, 9_000_000_000L, true, new BigDecimal("12.50"), "{\"a\":1}",
          java.time.LocalDate.parse("2026-12-11"), at, ref, new byte[] {1, 2}, "sad", 0.5)
          .lastInsertId();
      Row row = DB.selectOne(Row.class, "select * from things where id = ?", id);
      assertThat(row.string("name")).isEqualTo("Ada");
      assertThat(row.stringOrNull("body")).isNull();
      assertThat(row.intValue("count")).isEqualTo(3);
      assertThat(row.longValue("big")).isEqualTo(9_000_000_000L);
      assertThat(row.bool("flag")).isTrue();
      assertThat(row.doubleValue("price")).isEqualTo(12.5);
      assertThat(row.string("data")).isEqualTo("{\"a\":1}");
      assertThat(row.localDate("day")).hasToString("2026-12-11");
      assertThat(row.instant("at")).isEqualTo(at);
      assertThat(row.uuid("ref")).isEqualTo(ref);
      assertThat(row.bytes("blob")).containsExactly(1, 2);
      assertThat(row.string("mood")).isEqualTo("sad");
      assertThat(row.doubleValue("ratio")).isEqualTo(0.5);
    });
  }

  @Test
  void columnsAreNotNullUnlessNullable() throws Exception {
    test.run(() -> {
      Schema.create("people", t -> {
        t.id();
        t.string("name");
        t.string("nickname").nullable();
      });
      DB.exec("insert into people (name) values (?)", "Ada");
      assertThatThrownBy(() -> DB.exec("insert into people (nickname) values (?)", "ad"))
          .isInstanceOf(QueryException.class)
          .hasMessageContaining("insert into people");
      assertThat(DB.select(String.class, "select name from people")).containsExactly("Ada");
    });
  }

  @Test
  void appliesDefaultsAndEscapesQuotesInThem() throws Exception {
    test.run(() -> {
      Schema.create("settings", t -> {
        t.id();
        t.string("motto").defaultValue("it's a 'quoted' \\ default");
        t.integer("votes").defaultValue(5);
        t.bool("active").defaultValue(true);
        t.string("lower").defaultValue(DB.raw("lower('ABC')"));
        t.timestamp("made").useCurrent();
      });
      DB.exec("insert into settings default values");
      Row row = DB.selectOne(Row.class, "select * from settings");
      assertThat(row.string("motto")).isEqualTo("it's a 'quoted' \\ default");
      assertThat(row.intValue("votes")).isEqualTo(5);
      assertThat(row.bool("active")).isTrue();
      assertThat(row.string("lower")).isEqualTo("abc");
      assertThat(row.string("made")).isNotEmpty();
    });
  }

  @Test
  void aDefaultCannotInjectSql() throws Exception {
    test.run(() -> {
      Schema.create("safe", t -> t.string("a").defaultValue("x'); drop table safe; --"));
      DB.exec("insert into safe default values");
      assertThat(DB.select(String.class, "select a from safe"))
          .containsExactly("x'); drop table safe; --");
    });
  }

  @Test
  void enumerationRejectsOtherValues() throws Exception {
    test.run(() -> {
      Schema.create("moods", t -> t.enumeration("mood", "happy", "it's"));
      DB.exec("insert into moods (mood) values (?)", "it's");
      assertThat(failure(() -> DB.exec("insert into moods (mood) values (?)", "angry")).failure())
          .isEqualTo(DatabaseFailure.CHECK_VIOLATION);
    });
  }

  @Test
  void uniqueIndexIsEnforcedAndNamedAfterTableAndColumns() throws Exception {
    test.run(() -> {
      Schema.create("users", t -> {
        t.id();
        t.string("email").unique();
        t.integer("team_id");
        t.integer("year");
        t.unique("team_id", "year");
        t.index("team_id", "year").name("by_team");
        t.string("nick").index();
      });
      assertThat(indexNames("users")).containsExactly(
          "by_team", "users_email_unique", "users_nick_index", "users_team_id_year_unique");
      DB.exec("insert into users (email, team_id, year, nick) values (?, ?, ?, ?)",
          "a@x.com", 1, 2026, "a");
      assertThat(failure(() -> DB.exec(
          "insert into users (email, team_id, year, nick) values (?, ?, ?, ?)",
          "a@x.com", 2, 2026, "b")).failure()).isEqualTo(DatabaseFailure.UNIQUE_VIOLATION);
      assertThat(failure(() -> DB.exec(
          "insert into users (email, team_id, year, nick) values (?, ?, ?, ?)",
          "b@x.com", 1, 2026, "c")).failure()).isEqualTo(DatabaseFailure.UNIQUE_VIOLATION);
    });
  }

  @Test
  void aCompositePrimaryKeyIsEnforced() throws Exception {
    test.run(() -> {
      Schema.create("pivot", t -> {
        t.integer("a");
        t.integer("b");
        t.primary("a", "b");
      });
      DB.exec("insert into pivot (a, b) values (1, 1)");
      DB.exec("insert into pivot (a, b) values (1, 2)");
      assertThat(failure(() -> DB.exec("insert into pivot (a, b) values (1, 1)")).failure())
          .isEqualTo(DatabaseFailure.UNIQUE_VIOLATION);
    });
  }

  @Test
  void foreignKeyCascadesOnDelete() throws Exception {
    test.run(() -> {
      Schema.create("users", t -> {
        t.id();
        t.string("name");
      });
      Schema.create("posts", t -> {
        t.id();
        t.foreignId("user_id").constrained().cascadeOnDelete();
        t.string("title");
      });
      DB.exec("insert into users (name) values ('Ada')");
      DB.exec("insert into posts (user_id, title) values (1, 'one'), (1, 'two')");
      assertThat(failure(() -> DB.exec("insert into posts (user_id, title) values (9, 'x')"))
          .failure()).isEqualTo(DatabaseFailure.FOREIGN_KEY_VIOLATION);
      DB.exec("delete from users where id = 1");
      assertThat(DB.selectOne(Long.class, "select count(*) from posts")).isZero();
    });
  }

  @Test
  void foreignKeyCanNullOrRestrictOnDelete() throws Exception {
    test.run(() -> {
      Schema.create("users", t -> t.id());
      Schema.create("posts", t -> {
        t.id();
        t.foreignId("editor_id").nullable().constrained("users").nullOnDelete();
        t.foreignId("owner_id").nullable().references("users").restrictOnDelete();
      });
      DB.exec("insert into users default values");
      DB.exec("insert into users default values");
      DB.exec("insert into posts (editor_id, owner_id) values (1, 2)");
      DB.exec("delete from users where id = 1");
      assertThat(DB.selectOne(Row.class, "select * from posts").isNull("editor_id")).isTrue();
      QueryException e = failure(() -> DB.exec("delete from users where id = 2"));
      // SQLite reports a restricting key as a trigger error; it still counts as a foreign key.
      assertThat(e.failure()).isEqualTo(DatabaseFailure.FOREIGN_KEY_VIOLATION);
    });
  }

  @Test
  void foreignKeyOnExistingColumnsAndAParentThatHasAKey() throws Exception {
    test.run(() -> {
      Schema.create("teams", t -> {
        t.string("code");
        t.primary("code");
      });
      Schema.create("members", t -> {
        t.id();
        t.string("team_code");
        t.foreign("team_code").references("teams", "code").cascadeOnDelete();
      });
      DB.exec("insert into teams (code) values ('red')");
      DB.exec("insert into members (team_code) values ('red')");
      assertThat(failure(() -> DB.exec("insert into members (team_code) values ('blue')"))
          .failure()).isEqualTo(DatabaseFailure.FOREIGN_KEY_VIOLATION);
    });
  }

  @Test
  void alterAddsRenamesAndDropsColumns() throws Exception {
    test.run(() -> {
      Schema.create("people", t -> {
        t.id();
        t.string("name");
        t.string("legacy").nullable();
      });
      DB.exec("insert into people (name) values ('Ada')");
      Schema.alter("people", t -> {
        t.string("nickname").nullable();
        t.integer("age").defaultValue(0);
        t.renameColumn("name", "full_name");
        t.dropColumn("legacy");
      });
      assertThat(Schema.columns("people")).extracting(ColumnInfo::name)
          .containsExactly("id", "full_name", "nickname", "age");
      Row row = DB.selectOne(Row.class, "select * from people");
      assertThat(row.string("full_name")).isEqualTo("Ada");
      assertThat(row.intValue("age")).isZero();
    });
  }

  @Test
  void alterAddsAndDropsIndexes() throws Exception {
    test.run(() -> {
      Schema.create("people", t -> {
        t.id();
        t.string("email");
        t.string("city").nullable();
      });
      Schema.alter("people", t -> {
        t.unique("email");
        t.index("city");
      });
      assertThat(indexNames("people")).containsExactly("people_city_index", "people_email_unique");
      DB.exec("insert into people (email) values ('a')");
      assertThat(failure(() -> DB.exec("insert into people (email) values ('a')")).failure())
          .isEqualTo(DatabaseFailure.UNIQUE_VIOLATION);
      Schema.alter("people", t -> {
        t.dropUnique("people_email_unique");
        t.dropIndex("people_city_index");
      });
      assertThat(indexNames("people")).isEmpty();
      DB.exec("insert into people (email) values ('a')");
    });
  }

  @Test
  void alterDropsTimestampsAndSoftDeletes() throws Exception {
    test.run(() -> {
      Schema.create("posts", t -> {
        t.id();
        t.timestamps();
        t.softDeletes();
        t.rememberToken();
      });
      assertThat(Schema.columns("posts")).extracting(ColumnInfo::name)
          .containsExactly("id", "created_at", "updated_at", "deleted_at", "remember_token");
      Schema.alter("posts", t -> {
        t.dropTimestamps();
        t.dropSoftDeletes();
      });
      assertThat(Schema.columns("posts")).extracting(ColumnInfo::name)
          .containsExactly("id", "remember_token");
    });
  }

  @Test
  void addingAForeignKeyToAnExistingTableIsUnsupportedOnSqlite() throws Exception {
    test.run(() -> {
      Schema.create("users", t -> t.id());
      Schema.create("posts", t -> t.id());
      assertThatThrownBy(() -> Schema.alter("posts", t -> t.foreignId("user_id").nullable()
          .constrained()))
          .isInstanceOf(UnsupportedOperationException.class)
          .hasMessageContaining("SQLite does not support adding a foreign key");
      assertThat(Schema.hasColumn("posts", "user_id")).isFalse();
    });
  }

  @Test
  void renamesATable() throws Exception {
    test.run(() -> {
      Schema.create("old_name", t -> t.id());
      DB.exec("insert into old_name default values");
      Schema.rename("old_name", "new_name");
      assertThat(Schema.hasTable("old_name")).isFalse();
      assertThat(Schema.hasTable("new_name")).isTrue();
      assertThat(DB.selectOne(Long.class, "select count(*) from new_name")).isOne();
    });
  }

  @Test
  void dropFailsForAMissingTableButDropIfExistsDoesNot() throws Exception {
    test.run(() -> {
      Schema.create("things", t -> t.id());
      Schema.drop("things");
      assertThat(Schema.hasTable("things")).isFalse();
      assertThatThrownBy(() -> Schema.drop("things")).isInstanceOf(QueryException.class);
      Schema.dropIfExists("things");
      Schema.create("things", t -> t.id());
      Schema.dropIfExists("things");
      assertThat(Schema.hasTable("things")).isFalse();
    });
  }

  @Test
  void looksAtTablesAndColumns() throws Exception {
    test.run(() -> {
      Schema.create("b_table", t -> {
        t.id();
        t.string("name");
        t.text("about").nullable();
        t.integer("age").nullable();
      });
      Schema.create("a_table", t -> t.id());
      assertThat(Schema.tables()).containsExactly("a_table", "b_table");
      assertThat(Schema.hasTable("b_table")).isTrue();
      assertThat(Schema.hasTable("nope")).isFalse();
      assertThat(Schema.hasColumn("b_table", "NAME")).isTrue();
      assertThat(Schema.hasColumn("b_table", "nope")).isFalse();
      assertThat(Schema.hasColumns("b_table", "id", "name", "age")).isTrue();
      assertThat(Schema.hasColumns("b_table", "id", "nope")).isFalse();
      assertThat(Schema.columns("b_table")).containsExactly(
          new ColumnInfo("id", "integer", false),
          new ColumnInfo("name", "varchar(255)", false),
          new ColumnInfo("about", "text", true),
          new ColumnInfo("age", "integer", true));
      assertThat(Schema.columns("nope")).isEmpty();
    });
  }

  @Test
  void rejectedNamesRunNothing() throws Exception {
    test.run(() -> {
      assertThatThrownBy(() -> Schema.create("x; drop table y", t -> t.id()))
          .isInstanceOf(IllegalArgumentException.class);
      assertThatThrownBy(() -> Schema.create("fine", t -> {
        t.id();
        t.string("na me");
      })).isInstanceOf(IllegalArgumentException.class);
      assertThatThrownBy(() -> Schema.drop("a\"b")).isInstanceOf(IllegalArgumentException.class);
      assertThatThrownBy(() -> Schema.rename("fine", "x y"))
          .isInstanceOf(IllegalArgumentException.class);
      assertThat(Schema.tables()).isEmpty();
    });
  }

  @Test
  void aFailingCreateLeavesNoTableBehind() throws Exception {
    test.run(() -> {
      Schema.create("first", t -> {
        t.id();
        t.string("a");
        t.index("a").name("taken");
      });
      assertThatThrownBy(() -> Schema.create("second", t -> {
        t.id();
        t.string("a");
        t.index("a").name("taken");
      })).isInstanceOf(QueryException.class);
      assertThat(Schema.hasTable("second")).isFalse();
    });
  }

  @Test
  void dropAllTablesIgnoresForeignKeyOrder() throws Exception {
    test.run(() -> {
      Schema.create("users", t -> t.id());
      Schema.create("posts", t -> {
        t.id();
        t.foreignId("user_id").constrained();
      });
      Schema.create("comments", t -> {
        t.id();
        t.foreignId("post_id").constrained();
      });
      DB.exec("insert into users default values");
      DB.exec("insert into posts (user_id) values (1)");
      DB.exec("insert into comments (post_id) values (1)");
      Schema.dropAllTables();
      assertThat(Schema.tables()).isEmpty();
      Schema.dropAllTables();
    });
  }

  @Test
  void aSchemaManagerWorksOnAGivenDatabase() {
    SchemaManager schema = Schema.on(test.db());
    schema.create("things", t -> t.id());
    assertThat(schema.hasTable("things")).isTrue();
    assertThat(schema.tables()).containsExactly("things");
  }
}
