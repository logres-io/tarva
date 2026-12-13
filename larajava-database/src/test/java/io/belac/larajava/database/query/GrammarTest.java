package io.belac.larajava.database.query;

import static io.belac.larajava.database.Dialect.MARIADB;
import static io.belac.larajava.database.Dialect.MYSQL;
import static io.belac.larajava.database.Dialect.POSTGRES;
import static io.belac.larajava.database.Dialect.SQLITE;
import static io.belac.larajava.database.query.Queries.on;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.belac.larajava.database.DB;
import io.belac.larajava.database.Dialect;
import io.belac.larajava.database.Values;
import java.util.List;
import org.junit.jupiter.api.Test;

/// The SQL each dialect gets, compiled without a database.
class GrammarTest {

  private static final Dialect[] ALL = {POSTGRES, MYSQL, MARIADB, SQLITE};

  /// `"` on PostgreSQL and SQLite, a backtick on MySQL and MariaDB.
  private static String q(Dialect dialect, String sql) {
    return dialect == MYSQL || dialect == MARIADB ? sql.replace('"', '`') : sql;
  }

  @Test
  void quotesNamesAndBindsEveryValueOnEveryDialect() {
    for (Dialect d : ALL) {
      Sql sql = on(d, "posts")
          .select("id", "posts.title as t", "users.*")
          .join("users", "users.id", "=", "posts.user_id")
          .whereEq("votes", 1)
          .orWhereGroup(g -> g.whereGt("votes", 5).whereNull("body"))
          .orderByDesc("created_at")
          .limit(10)
          .offset(20)
          .toSql();

      assertThat(sql.sql()).isEqualTo(q(d,
          "select \"id\", \"posts\".\"title\" as \"t\", \"users\".* from \"posts\""
              + " inner join \"users\" on \"users\".\"id\" = \"posts\".\"user_id\""
              + " where \"votes\" = ? or (\"votes\" > ? and \"body\" is null)"
              + " order by \"created_at\" desc limit ? offset ?"));
      assertThat(sql.args()).containsExactly(1, 5, 10, 20);
    }
  }

  @Test
  void selectsEverythingByDefault() {
    assertThat(on(SQLITE, "posts").toSql().sql()).isEqualTo("select * from \"posts\"");
    assertThat(on(SQLITE, "posts").distinct().select("title").toSql().sql())
        .isEqualTo("select distinct \"title\" from \"posts\"");
  }

  @Test
  void writesEachWhereForm() {
    Sql sql = on(POSTGRES, "posts")
        .whereNe("a", 1).whereLt("b", 2).whereLe("c", 3).whereGe("d", 4)
        .orWhereNe("e", 5).orWhereLt("f", 6).orWhereLe("g", 7).orWhereGt("h", 8)
        .orWhereGe("i", 9).orWhereEq("j", 10).where("k", "<>", 11).orWhere("l", "not like", "x%")
        .toSql();

    assertThat(sql.sql()).isEqualTo("select * from \"posts\" where \"a\" != ? and \"b\" < ?"
        + " and \"c\" <= ? and \"d\" >= ? or \"e\" != ? or \"f\" < ? or \"g\" <= ? or \"h\" > ?"
        + " or \"i\" >= ? or \"j\" = ? and \"k\" <> ? or \"l\" not like ?");
    assertThat(sql.args()).containsExactly(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, "x%");
  }

  @Test
  void turnsNullEqualityIntoIsNull() {
    Sql sql = on(SQLITE, "posts").whereEq("body", null).whereNe("user_id", null)
        .where("title", "<>", null).whereNotNull("rating").toSql();

    assertThat(sql.sql()).isEqualTo("select * from \"posts\" where \"body\" is null"
        + " and \"user_id\" is not null and \"title\" is not null and \"rating\" is not null");
    assertThat(sql.args()).isEmpty();
  }

  @Test
  void writesInBetweenColumnAndRawConditions() {
    Sql sql = on(SQLITE, "posts")
        .whereIn("id", List.of(1, 2, 3))
        .whereNotIn("user_id", List.of(9))
        .whereBetween("votes", 10, 20)
        .whereColumn("updated_at", ">", "created_at")
        .whereRaw("length(title) > ?", 3)
        .orWhereRaw("id in (?)", DB.in(List.of(7, 8)))
        .toSql();

    assertThat(sql.sql()).isEqualTo("select * from \"posts\" where \"id\" in (?, ?, ?)"
        + " and \"user_id\" not in (?) and \"votes\" between ? and ?"
        + " and \"updated_at\" > \"created_at\" and length(title) > ? or id in (?, ?)");
    assertThat(sql.args()).containsExactly(1, 2, 3, 9, 10, 20, 3, 7, 8);
  }

  @Test
  void emptyWhereInMatchesNothingAndEmptyWhereNotInMatchesEverything() {
    assertThat(on(POSTGRES, "posts").whereIn("id", List.of()).toSql().sql())
        .isEqualTo("select * from \"posts\" where 0 = 1");
    assertThat(on(POSTGRES, "posts").whereNotIn("id", List.of()).toSql().sql())
        .isEqualTo("select * from \"posts\" where 1 = 1");
  }

  @Test
  void skipsEmptyGroupsAndAppliesWhenOnlyWhenTrue() {
    Sql sql = on(SQLITE, "posts")
        .whereGroup(g -> { })
        .when(false, w -> w.whereEq("a", 1))
        .when(true, w -> w.whereEq("b", 2))
        .whereGroup(g -> g.whereEq("c", 3).orWhereGroup(h -> h.whereEq("d", 4).whereEq("e", 5)))
        .toSql();

    assertThat(sql.sql()).isEqualTo(
        "select * from \"posts\" where \"b\" = ? and (\"c\" = ? or (\"d\" = ? and \"e\" = ?))");
    assertThat(sql.args()).containsExactly(2, 3, 4, 5);
  }

  @Test
  void writesLikeWithTheRequestedCaseSensitivityPerDialect() {
    assertThat(like(POSTGRES, false)).isEqualTo("\"title\" ilike ? and \"body\" not ilike ?");
    assertThat(like(POSTGRES, true)).isEqualTo("\"title\" like ? and \"body\" not like ?");
    assertThat(like(MYSQL, false)).isEqualTo("`title` like ? and `body` not like ?");
    assertThat(like(MYSQL, true))
        .isEqualTo("`title` like binary ? and `body` not like binary ?");
    assertThat(like(MARIADB, true))
        .isEqualTo("`title` like binary ? and `body` not like binary ?");
    assertThat(like(SQLITE, false)).isEqualTo("\"title\" like ? and \"body\" not like ?");
    assertThat(like(SQLITE, true)).isEqualTo("\"title\" glob ? and \"body\" not glob ?");
  }

  private static String like(Dialect d, boolean caseSensitive) {
    String sql = on(d, "posts").whereLike("title", "A%", caseSensitive)
        .whereNotLike("body", "b_", caseSensitive).toSql().sql();
    return sql.substring(sql.indexOf(" where ") + 7);
  }

  @Test
  void rewritesLikePatternsToGlobForCaseSensitiveSqlite() {
    Sql sql = on(SQLITE, "posts").whereLike("title", "50% [a]_*?", true).toSql();

    assertThat(sql.args()).containsExactly("50* [[]a]?[*][?]");
    assertThat(on(POSTGRES, "posts").whereLike("title", "50%", true).toSql().args())
        .containsExactly("50%");
  }

  @Test
  void ordersRandomlyPerDialect() {
    assertThat(on(POSTGRES, "posts").inRandomOrder().toSql().sql())
        .isEqualTo("select * from \"posts\" order by random()");
    assertThat(on(SQLITE, "posts").inRandomOrder().toSql().sql())
        .isEqualTo("select * from \"posts\" order by random()");
    assertThat(on(MYSQL, "posts").inRandomOrder().toSql().sql())
        .isEqualTo("select * from `posts` order by rand()");
    assertThat(on(MARIADB, "posts").inRandomOrder().toSql().sql())
        .isEqualTo("select * from `posts` order by rand()");
  }

  @Test
  void writesOrdersGroupsHavingsAndReorders() {
    Sql sql = on(SQLITE, "posts")
        .selectRaw("user_id, count(*) as total")
        .groupBy("user_id", "posts.title")
        .having("total", ">", 1)
        .havingRaw("sum(votes) < ?", 100)
        .orderBy("user_id")
        .latest()
        .oldest("title")
        .latest("votes")
        .orderByRaw("length(title) desc, ?", 1)
        .toSql();

    assertThat(sql.sql()).isEqualTo("select user_id, count(*) as total from \"posts\""
        + " group by \"user_id\", \"posts\".\"title\" having \"total\" > ? and sum(votes) < ?"
        + " order by \"user_id\" asc, \"created_at\" desc, \"title\" asc, \"votes\" desc,"
        + " length(title) desc, ?");
    assertThat(sql.args()).containsExactly(1, 100, 1);

    assertThat(on(SQLITE, "posts").orderBy("a").oldest().reorder().orderByDesc("b").toSql().sql())
        .isEqualTo("select * from \"posts\" order by \"b\" desc");
  }

  @Test
  void bindsSelectRawValuesBeforeWhereValues() {
    Sql sql = on(SQLITE, "posts").select("id").selectRaw("votes * ? as score", 2)
        .whereEq("id", 1).toSql();

    assertThat(sql.sql())
        .isEqualTo("select \"id\", votes * ? as score from \"posts\" where \"id\" = ?");
    assertThat(sql.args()).containsExactly(2, 1);
  }

  @Test
  void writesEveryJoinKind() {
    Sql sql = on(POSTGRES, "posts as p")
        .leftJoin("users as u", "u.id", "=", "p.user_id")
        .rightJoin("teams", "teams.id", "=", "u.team_id")
        .crossJoin("tags")
        .toSql();

    assertThat(sql.sql()).isEqualTo("select * from \"posts\" as \"p\""
        + " left join \"users\" as \"u\" on \"u\".\"id\" = \"p\".\"user_id\""
        + " right join \"teams\" on \"teams\".\"id\" = \"u\".\"team_id\" cross join \"tags\"");
  }

  @Test
  void writesForPageAsLimitAndOffset() {
    Sql sql = on(SQLITE, "posts").forPage(3, 15).toSql();

    assertThat(sql.sql()).isEqualTo("select * from \"posts\" limit ? offset ?");
    assertThat(sql.args()).containsExactly(15, 30);
  }

  @Test
  void givesAnOffsetWithoutALimitTheNoLimitEachDialectNeeds() {
    assertThat(on(POSTGRES, "posts").offset(5).toSql().sql())
        .isEqualTo("select * from \"posts\" offset ?");
    assertThat(on(SQLITE, "posts").offset(5).toSql().sql())
        .isEqualTo("select * from \"posts\" limit -1 offset ?");
    assertThat(on(MYSQL, "posts").offset(5).toSql().sql())
        .isEqualTo("select * from `posts` limit 18446744073709551615 offset ?");
  }

  @Test
  void writesLocksPerDialect() {
    assertThat(on(POSTGRES, "posts").lockForUpdate().toSql().sql())
        .isEqualTo("select * from \"posts\" for update");
    assertThat(on(POSTGRES, "posts").sharedLock().toSql().sql())
        .isEqualTo("select * from \"posts\" for share");
    assertThat(on(MYSQL, "posts").lockForUpdate().toSql().sql())
        .isEqualTo("select * from `posts` for update");
    assertThat(on(MYSQL, "posts").sharedLock().toSql().sql())
        .isEqualTo("select * from `posts` lock in share mode");
    assertThat(on(MARIADB, "posts").sharedLock().toSql().sql())
        .isEqualTo("select * from `posts` lock in share mode");
    assertThat(on(SQLITE, "posts").lockForUpdate().toSql().sql())
        .isEqualTo("select * from \"posts\"");
    assertThat(on(SQLITE, "posts").sharedLock().toSql().sql())
        .isEqualTo("select * from \"posts\"");
  }

  @Test
  void writesAggregatesExistsAndPagesWithoutOrderOrLimit() {
    Query query = on(POSTGRES, "posts").whereEq("a", 1).orWhereEq("b", 2).orderBy("id").limit(5);
    Grammar g = Grammar.of(POSTGRES);

    assertThat(g.aggregate(query, "count(*)").sql())
        .isEqualTo("select count(*) as \"aggregate\" from \"posts\" where \"a\" = ? or \"b\" = ?");
    assertThat(g.exists(query).sql()).isEqualTo("select exists(select * from \"posts\""
        + " where \"a\" = ? or \"b\" = ? order by \"id\" asc limit ?) as \"exists\"");
    assertThat(g.countRows(on(POSTGRES, "posts").select("user_id").groupBy("user_id")).sql())
        .isEqualTo("select count(*) as \"aggregate\" from (select \"user_id\" from \"posts\""
            + " group by \"user_id\") as \"aggregate_table\"");

    Sql page = g.pageAfter(query, "\"id\"", 40L, false, 100).toSql();
    assertThat(page.sql()).isEqualTo("select * from \"posts\" where (\"a\" = ? or \"b\" = ?)"
        + " and \"id\" > ? order by \"id\" asc limit ?");
    assertThat(page.args()).containsExactly(1, 2, 40L, 100);
    assertThat(g.pageAfter(on(POSTGRES, "posts"), "\"id\"", null, true, 100).sql())
        .isEqualTo("select * from \"posts\" order by \"id\" asc limit ?");
  }

  @Test
  void rendersTheWritesItWouldRun() {
    Sql update = on(POSTGRES, "posts").whereEq("id", 3)
        .toUpdateSql(Values.of("title", "x", "votes", DB.raw("votes + ?", 1)));
    assertThat(update.sql())
        .isEqualTo("update \"posts\" set \"title\" = ?, \"votes\" = votes + ? where \"id\" = ?");
    assertThat(update.args()).containsExactly("x", 1, 3);

    Sql delete = on(MYSQL, "posts").whereIn("id", List.of(1, 2)).toDeleteSql();
    assertThat(delete.sql()).isEqualTo("delete from `posts` where `id` in (?, ?)");
    assertThat(delete.args()).containsExactly(1, 2);

    Sql insert = on(SQLITE, "posts")
        .toInsertSql(Values.of("title", "a", "votes", 1), Values.of("votes", 2, "title", "b"));
    assertThat(insert.sql())
        .isEqualTo("insert into \"posts\" (\"title\", \"votes\") values (?, ?), (?, ?)");
    assertThat(insert.args()).containsExactly("a", 1, "b", 2);

    assertThatThrownBy(() -> on(SQLITE, "posts").toInsertSql())
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> on(SQLITE, "posts").limit(1).toDeleteSql())
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void writesInsertOrIgnorePerDialect() {
    List<Values> rows =
        List.of(Values.of("name", "a", "hits", 1), Values.of("hits", 2, "name", "b"));

    assertThat(insert(POSTGRES, rows, true).sql()).isEqualTo(
        "insert into \"counters\" (\"name\", \"hits\") values (?, ?), (?, ?)"
            + " on conflict do nothing");
    assertThat(insert(SQLITE, rows, true).sql()).isEqualTo(
        "insert or ignore into \"counters\" (\"name\", \"hits\") values (?, ?), (?, ?)");
    assertThat(insert(MYSQL, rows, true).sql())
        .isEqualTo("insert ignore into `counters` (`name`, `hits`) values (?, ?), (?, ?)");
    assertThat(insert(MARIADB, rows, true).sql())
        .isEqualTo("insert ignore into `counters` (`name`, `hits`) values (?, ?), (?, ?)");
    assertThat(insert(SQLITE, rows, false).args()).containsExactly("a", 1, "b", 2);
  }

  private static Sql insert(Dialect d, List<Values> rows, boolean ignore) {
    return Grammar.of(d).insert(on(d, "counters"), rows, ignore).toSql();
  }

  @Test
  void insertsRawValuesInPlaceAndEmptyRowsAsDefaults() {
    Sql sql = Grammar.of(SQLITE).insert(on(SQLITE, "posts"),
        List.of(Values.of("title", DB.raw("upper(?)", "x"), "votes", 2)), false).toSql();

    assertThat(sql.sql())
        .isEqualTo("insert into \"posts\" (\"title\", \"votes\") values (upper(?), ?)");
    assertThat(sql.args()).containsExactly("x", 2);
    assertThat(Grammar.of(POSTGRES).insert(on(POSTGRES, "posts"), List.of(Values.of()), false)
        .sql()).isEqualTo("insert into \"posts\" default values");
    assertThat(Grammar.of(MYSQL).insert(on(MYSQL, "posts"), List.of(Values.of()), false).sql())
        .isEqualTo("insert into `posts` () values ()");
  }

  @Test
  void refusesInsertRowsWithDifferentColumns() {
    assertThatThrownBy(() -> Grammar.of(SQLITE).insert(on(SQLITE, "posts"),
            List.of(Values.of("a", 1), Values.of("b", 2)), false))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("same columns");
  }

  @Test
  void readsTheNewIdWithReturningOnPostgresOnly() {
    Values row = Values.of("title", "x");

    assertThat(Grammar.of(POSTGRES).insertGetId(on(POSTGRES, "posts"), row).sql())
        .isEqualTo("insert into \"posts\" (\"title\") values (?) returning \"id\"");
    assertThat(Grammar.of(SQLITE).insertGetId(on(SQLITE, "posts"), row).sql())
        .isEqualTo("insert into \"posts\" (\"title\") values (?)");
    assertThat(Grammar.of(MYSQL).insertGetId(on(MYSQL, "posts"), row).sql())
        .isEqualTo("insert into `posts` (`title`) values (?)");
  }

  @Test
  void writesUpsertPerDialect() {
    List<Values> rows = List.of(Values.of("name", "a", "hits", 1, "note", "n"));
    List<String> unique = List.of("name");
    List<String> update = List.of("hits", "note");
    String insert = "insert into \"counters\" (\"name\", \"hits\", \"note\") values (?, ?, ?)";

    for (Dialect d : List.of(POSTGRES, SQLITE)) {
      assertThat(Grammar.of(d).upsert(on(d, "counters"), rows, unique, update).sql())
          .isEqualTo(insert + " on conflict (\"name\") do update set"
              + " \"hits\" = \"excluded\".\"hits\", \"note\" = \"excluded\".\"note\"");
    }
    for (Dialect d : List.of(MYSQL, MARIADB)) {
      assertThat(Grammar.of(d).upsert(on(d, "counters"), rows, unique, update).sql())
          .isEqualTo(q(d, insert) + " on duplicate key update"
              + " `hits` = values(`hits`), `note` = values(`note`)");
    }
  }

  @Test
  void writesUpdatesAndDeletesWithTheirWheres() {
    for (Dialect d : ALL) {
      Grammar g = Grammar.of(d);
      Sql update = g.update(on(d, "posts").whereEq("id", 3),
          Values.of("title", "t", "votes", DB.raw("votes + ?", 1))).toSql();
      assertThat(update.sql()).isEqualTo(q(d,
          "update \"posts\" set \"title\" = ?, \"votes\" = votes + ? where \"id\" = ?"));
      assertThat(update.args()).containsExactly("t", 1, 3);
      assertThat(g.delete(on(d, "posts").whereIn("name", List.of("a", "b"))).sql())
          .isEqualTo(q(d, "delete from \"posts\" where \"name\" in (?, ?)"));
    }
  }

  @Test
  void onPostgresWholeNumbersInAListBindAsOneArray() {
    Sql in = on(Dialect.POSTGRES, "posts").whereIn("id", List.of(1, 2L, (short) 3)).toSql();
    assertThat(in.sql()).isEqualTo("select * from \"posts\" where \"id\" = any(?::bigint[])");
    assertThat(in.args()).hasSize(1);
    assertThat((long[]) in.args().getFirst()).containsExactly(1L, 2L, 3L);

    assertThat(on(Dialect.POSTGRES, "posts").whereNotIn("id", List.of(7)).toSql().sql())
        .isEqualTo("select * from \"posts\" where \"id\" <> all(?::bigint[])");
    // The same text for one key as for a thousand: one prepared statement.
    assertThat(on(Dialect.POSTGRES, "posts").whereIn("id", List.of(1)).toSql().sql())
        .isEqualTo(on(Dialect.POSTGRES, "posts").whereIn("id", List.of(1, 2, 3, 4)).toSql().sql());

    // Anything else keeps one placeholder per item, as do the other databases.
    assertThat(on(Dialect.POSTGRES, "posts").whereIn("name", List.of("a", "b")).toSql().sql())
        .isEqualTo("select * from \"posts\" where \"name\" in (?, ?)");
    assertThat(on(Dialect.POSTGRES, "posts").whereIn("id", List.of(1, "b")).toSql().sql())
        .isEqualTo("select * from \"posts\" where \"id\" in (?, ?)");
    assertThat(on(Dialect.SQLITE, "posts").whereIn("id", List.of(1, 2)).toSql().sql())
        .isEqualTo("select * from \"posts\" where \"id\" in (?, ?)");
    assertThat(on(Dialect.MYSQL, "posts").whereIn("id", List.of(1, 2)).toSql().sql())
        .isEqualTo("select * from `posts` where `id` in (?, ?)");
  }

  @Test
  void refusesUpdatesAndDeletesWithJoinsOrLimits() {
    Grammar g = Grammar.of(SQLITE);

    assertThatThrownBy(() -> g.update(on(SQLITE, "posts").limit(1), Values.of("a", 1)))
        .isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> g.delete(on(SQLITE, "posts").join("users", "a", "=", "b")))
        .isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> g.update(on(SQLITE, "posts"), Values.of()))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void writesTruncatePerDialect() {
    assertThat(Grammar.of(POSTGRES).truncate(on(POSTGRES, "posts")))
        .isEqualTo("truncate table \"posts\" restart identity cascade");
    assertThat(Grammar.of(MYSQL).truncate(on(MYSQL, "posts"))).isEqualTo("truncate table `posts`");
    assertThat(Grammar.of(MARIADB).truncate(on(MARIADB, "posts")))
        .isEqualTo("truncate table `posts`");
    assertThat(Grammar.of(SQLITE).truncate(on(SQLITE, "posts as p")))
        .isEqualTo("delete from \"posts\"");
  }

  @Test
  void sqlNamesTheStatementButNeverTheValues() {
    Sql sql = on(SQLITE, "users").whereEq("password", "hunter2").toSql();

    assertThat(sql.toString()).contains("\"password\" = ?").doesNotContain("hunter2");
    assertThat(sql.args()).containsExactly("hunter2");
  }

  @Test
  void needsADatabaseToRun() {
    assertThatThrownBy(() -> on(SQLITE, "posts").count())
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("no database");
  }
}
