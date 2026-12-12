package io.belac.larajava.database.query;

import static io.belac.larajava.database.Dialect.SQLITE;
import static io.belac.larajava.database.query.Queries.on;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.belac.larajava.database.DB;
import io.belac.larajava.database.Database;
import io.belac.larajava.database.TestDatabase;
import io.belac.larajava.database.Values;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class QuerySafetyTest {

  private TestDatabase test;
  private Database db;

  @BeforeEach
  void open() {
    test = Queries.open();
    db = test.db();
  }

  @AfterEach
  void close() {
    test.close();
  }

  private Query posts() {
    return Query.table(db, "posts");
  }

  @Test
  void refusesSqlInColumnNames() {
    List<String> attacks = List.of(
        "id; drop table posts", "id = 1 or 1", "\"id\"", "id--", "1id", "a.b.c", "id)",
        "title as t; --", "title as t.x", "title  as t", "", "x.*.y", "posts.*.*");
    for (String attack : attacks) {
      assertThatThrownBy(() -> posts().whereEq(attack, 1))
          .as(attack).isInstanceOf(IllegalArgumentException.class);
      assertThatThrownBy(() -> posts().select(attack))
          .as(attack).isInstanceOf(IllegalArgumentException.class);
      assertThatThrownBy(() -> posts().orderBy(attack))
          .as(attack).isInstanceOf(IllegalArgumentException.class);
    }
    assertThatThrownBy(() -> posts().groupBy("ok", "bad name"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> posts().whereIn("id)", List.of(1)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> posts().join("users u", "a", "=", "b"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> posts().whereColumn("a", "=", "b or 1=1"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> posts().update(Values.of("title = 'x', votes", 1)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> posts().insert(Values.of("title) values ('x'); --", 1)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> Query.table(db, "posts; drop table users"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void refusesSqlInAliases() {
    assertThatThrownBy(() -> posts().select("title as t from users --"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> posts().select("title as \"t\""))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> Query.table(db, "posts as p join users"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void refusesOperatorsOutsideTheAllowedSet() {
    for (String op : List.of("= 1 or 1 =", "in", "is", "; drop", "==", "ilike", "", "regexp")) {
      assertThatThrownBy(() -> posts().where("id", op, 1))
          .as(op).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("operator");
      assertThatThrownBy(() -> posts().having("id", op, 1))
          .as(op).isInstanceOf(IllegalArgumentException.class);
      assertThatThrownBy(() -> posts().join("users", "a", op, "b"))
          .as(op).isInstanceOf(IllegalArgumentException.class);
    }
    assertThat(posts().where("title", "LIKE", "a%").toSql().sql()).endsWith("\"title\" like ?");
  }

  @Test
  void leavesTheQueryUnchangedWhenAnArgumentIsRefused() {
    Query query = posts().whereEq("id", 1);

    assertThatThrownBy(() -> query.orWhere("bad name", "=", 2))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> query.whereEq("votes", DB.in(List.of(1))))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("whereIn");
    assertThatThrownBy(() -> query.orWhereRaw("votes in (?)", DB.in(List.of(1)), 2))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> query.whereEq("votes", DB.raw("? + ?", DB.in(List.of(1)))))
        .isInstanceOf(IllegalArgumentException.class);

    assertThat(query.toSql().sql()).isEqualTo("select * from \"posts\" where \"id\" = ?");
  }

  @Test
  void bindsValuesWithQuotesSafely() {
    String nasty = "it's \"quoted\" '); drop table posts; --";
    Queries.post(db, null, nasty, 1);

    assertThat(posts().whereEq("title", nasty).value(String.class, "title")).isEqualTo(nasty);
    assertThat(posts().whereLike("title", "it's%").count()).isEqualTo(1);
    assertThat(posts().whereIn("title", List.of(nasty, "' or 1=1 --")).count()).isEqualTo(1);
    assertThat(posts().whereEq("title", "' or '1'='1").count()).isZero();
    assertThat(posts().count()).isEqualTo(1);
    assertThat(posts().toSql().sql()).doesNotContain("it's");
  }

  @Test
  void neverPutsValuesInErrorMessages() {
    assertThatThrownBy(() -> posts().whereRaw("no_such_column = ?", "secret-value").count())
        .hasMessageNotContaining("secret-value");
    assertThatThrownBy(() -> posts().whereRaw("id in (?)", DB.in(List.of("secret-value")), "x"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("placeholders")
        .hasMessageNotContaining("secret-value");
  }

  @Test
  void refusesNegativeLimitsAndPagesBelowOne() {
    assertThatThrownBy(() -> on(SQLITE, "posts").limit(-1))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> on(SQLITE, "posts").forPage(0, 10))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
