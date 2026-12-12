package io.belac.larajava.database.query;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.belac.larajava.database.DB;
import io.belac.larajava.database.Database;
import io.belac.larajava.database.DatabaseFailure;
import io.belac.larajava.database.QueryException;
import io.belac.larajava.database.TestDatabase;
import io.belac.larajava.database.Values;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class QueryWriteTest {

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

  private Query counters() {
    return Query.table(db, "counters");
  }

  private int hits(String name) {
    return counters().whereEq("name", name).value(Integer.class, "hits");
  }

  @Test
  void insertsSeveralRowsWhateverTheColumnOrder() {
    Map<String, Object> map = new LinkedHashMap<>();
    map.put("votes", 3);
    map.put("title", "c");

    posts().insert(Values.of("title", "a", "votes", 1), Values.of("votes", 2, "title", "b"),
        Values.of(map));
    posts().insert();

    assertThat(posts().orderBy("id").get(row -> row.string("title") + row.intValue("votes")))
        .containsExactly("a1", "b2", "c3");
  }

  @Test
  void insertGetIdReturnsTheGeneratedId() {
    long first = posts().insertGetId(Values.of("title", "a"));
    long second = posts().insertGetId(Values.of("title", "b", "body", null));

    assertThat(first).isEqualTo(1);
    assertThat(second).isEqualTo(2);
    assertThat(posts().find(PostRow.class, second).title()).isEqualTo("b");
    assertThat(Query.table(db, "users").insertGetId(Values.of("name", "Ann", "email", "a@x")))
        .isEqualTo(1);
  }

  @Test
  void insertsRawValues() {
    posts().insert(Values.of("title", DB.raw("upper(?)", "shout"), "votes", DB.raw("2 * 21")));

    assertThat(posts().first(PostRow.class)).extracting(PostRow::title, PostRow::votes)
        .containsExactly("SHOUT", 42);
  }

  @Test
  void insertOrIgnoreSkipsDuplicatesAndCountsInsertedRows() {
    counters().insert(Values.of("name", "a", "hits", 1));

    long inserted = counters().insertOrIgnore(
        Values.of("name", "a", "hits", 99), Values.of("name", "b", "hits", 2));

    assertThat(inserted).isEqualTo(1);
    assertThat(hits("a")).isEqualTo(1);
    assertThat(hits("b")).isEqualTo(2);
    assertThat(counters().insertOrIgnore()).isZero();
  }

  @Test
  void upsertInsertsNewRowsAndUpdatesExistingOnes() {
    counters().insert(Values.of("name", "a", "hits", 1, "note", "old"));

    long affected = counters().upsert(
        List.of(Values.of("name", "a", "hits", 5, "note", "new"),
            Values.of("name", "b", "hits", 7, "note", "fresh")),
        List.of("name"), List.of("hits"));

    assertThat(affected).isEqualTo(2);
    assertThat(hits("a")).isEqualTo(5);
    assertThat(counters().whereEq("name", "a").value(String.class, "note")).isEqualTo("old");
    assertThat(hits("b")).isEqualTo(7);
  }

  @Test
  void upsertWithoutUpdateColumnsUpdatesEveryOtherColumn() {
    counters().insert(Values.of("name", "a", "hits", 1, "note", "old"));

    counters().upsert(List.of(Values.of("name", "a", "hits", 5, "note", "new")),
        List.of("name"), null);
    counters().upsert(List.of(Values.of("name", "a")), List.of("name"), null);

    assertThat(hits("a")).isEqualTo(5);
    assertThat(counters().whereEq("name", "a").value(String.class, "note")).isEqualTo("new");
    assertThat(counters().upsert(List.of(), List.of("name"), null)).isZero();
    assertThatThrownBy(() -> counters().upsert(List.of(Values.of("name", "x")), List.of(), null))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void updateOrInsertInsertsWhenMissingAndUpdatesWhenPresent() {
    counters().updateOrInsert(Values.of("name", "a"), Values.of("hits", 1));
    counters().updateOrInsert(Values.of("name", "a"), Values.of("hits", 2, "note", "n"));
    counters().updateOrInsert(Values.of("name", "a"), Values.of());

    assertThat(counters().count()).isEqualTo(1);
    assertThat(hits("a")).isEqualTo(2);
    assertThat(counters().value(String.class, "note")).isEqualTo("n");
  }

  @Test
  void updateReturnsTheRowsChangedAndAcceptsRawValues() {
    Queries.post(db, null, "a", 1);
    Queries.post(db, null, "b", 2);
    Queries.post(db, null, "c", 3);

    long changed = posts().whereGe("votes", 2).update(Values.of("votes", DB.raw("votes + ?", 1)));
    long none = posts().whereEq("title", "nope").update(Values.of("votes", 0));
    long titled = posts().whereEq("title", "a").update(Values.of("title", "it's", "body", null));

    assertThat(changed).isEqualTo(2);
    assertThat(none).isZero();
    assertThat(titled).isEqualTo(1);
    assertThat(posts().orderBy("id").pluck(String.class, "title"))
        .containsExactly("it's", "b", "c");
    assertThat(posts().orderBy("id").pluck(Integer.class, "votes")).containsExactly(1, 3, 4);
  }

  @Test
  void incrementsAndDecrements() {
    long id = Queries.post(db, null, "a", 10);
    Queries.post(db, null, "b", 10);

    assertThat(posts().whereEq("id", id).increment("votes", 5)).isEqualTo(1);
    assertThat(posts().whereEq("id", id).increment("votes")).isEqualTo(1);
    assertThat(posts().decrement("votes", 2)).isEqualTo(2);
    assertThat(posts().whereEq("id", id).decrement("votes")).isEqualTo(1);

    assertThat(posts().orderBy("id").pluck(Integer.class, "votes")).containsExactly(13, 8);
  }

  @Test
  void incrementsByADecimalAmount() {
    posts().insert(Values.of("title", "a", "rating", new BigDecimal("1.25")));

    posts().increment("rating", new BigDecimal("0.5"));
    posts().decrement("rating", 0.25);

    assertThat(posts().value(BigDecimal.class, "rating")).isEqualByComparingTo("1.5");
  }

  @Test
  void deleteReturnsTheRowsDeleted() {
    Queries.post(db, null, "a", 1);
    Queries.post(db, null, "b", 2);
    Queries.post(db, null, "c", 3);

    assertThat(posts().whereIn("title", List.of("a", "c")).delete()).isEqualTo(2);
    assertThat(posts().whereIn("title", List.of()).delete()).isZero();
    assertThat(posts().pluck(String.class, "title")).containsExactly("b");
    assertThat(posts().delete()).isEqualTo(1);
  }

  @Test
  void truncateEmptiesTheTableAndRestartsIds() {
    Queries.post(db, null, "a", 1);
    Queries.post(db, null, "b", 2);

    posts().truncate();
    long id = Queries.post(db, null, "c", 3);

    assertThat(posts().count()).isEqualTo(1);
    assertThat(id).isEqualTo(1);
  }

  @Test
  void truncatesTablesWithoutAutoincrement() {
    test.unprepared("create table plain (id integer primary key, name text)");
    Query.table(db, "plain").insert(Values.of("name", "a"));

    Query.table(db, "plain").truncate();

    assertThat(Query.table(db, "plain").count()).isZero();
  }

  @Test
  void reportsConstraintFailuresAsQueryExceptions() {
    Query.table(db, "users").insert(Values.of("name", "a", "email", "same@x"));

    Values duplicate = Values.of("name", "b", "email", "same@x");

    assertThatThrownBy(() -> Query.table(db, "users").insert(duplicate))
        .isInstanceOf(QueryException.class)
        .satisfies(e -> assertThat(((QueryException) e).failure())
            .isEqualTo(DatabaseFailure.UNIQUE_VIOLATION))
        .hasMessageNotContaining("same@x");
  }

  @Test
  void writesJoinInTheCallersTransaction() throws Exception {
    assertThatThrownBy(() -> db.transaction(() -> {
      posts().insert(Values.of("title", "a"));
      throw new IllegalStateException("roll back");
    })).hasMessage("roll back");

    assertThat(posts().count()).isZero();
  }
}
