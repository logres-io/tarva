package io.belac.larajava.database.query;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.belac.larajava.database.DB;
import io.belac.larajava.database.Database;
import io.belac.larajava.database.MultipleRowsException;
import io.belac.larajava.database.NotFoundException;
import io.belac.larajava.database.Row;
import io.belac.larajava.database.TestDatabase;
import io.belac.larajava.database.Values;
import io.belac.larajava.http.HttpException;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class QueryReadTest {

  private TestDatabase test;
  private Database db;
  private long ann;
  private long bob;

  @BeforeEach
  void open() {
    test = Queries.open();
    db = test.db();
    ann = users().insertGetId(Values.of("name", "Ann", "email", "ann@example.com"));
    bob = users().insertGetId(Values.of("name", "Bob", "email", "bob@example.com"));
  }

  @AfterEach
  void close() {
    test.close();
  }

  private Query posts() {
    return Query.table(db, "posts");
  }

  private Query users() {
    return Query.table(db, "users");
  }

  private void seed() {
    Queries.post(db, ann, "Alpha", 10);
    Queries.post(db, ann, "beta", 3);
    Queries.post(db, bob, "Gamma", 7);
    Queries.post(db, null, "delta", 0);
  }

  @Test
  void getsRecordsByTheirSnakeCaseColumns() {
    seed();

    List<PostRow> rows = posts().whereEq("user_id", ann).orderBy("id").get(PostRow.class);

    assertThat(rows).extracting(PostRow::title).containsExactly("Alpha", "beta");
    assertThat(rows.getFirst().userId()).isEqualTo(ann);
    assertThat(rows.getFirst().body()).isNull();
  }

  @Test
  void getsWithARowMapper() {
    seed();

    List<String> labels = posts().orderByDesc("votes").limit(2)
        .get(row -> row.string("title") + ":" + row.intValue("votes"));

    assertThat(labels).containsExactly("Alpha:10", "Gamma:7");
  }

  @Test
  void returnsEmptyListsWhenNothingMatches() {
    assertThat(posts().get(PostRow.class)).isEmpty();
    assertThat(posts().pluck(String.class, "title")).isEmpty();
  }

  @Test
  void respectsOrPrecedenceInsideGroups() {
    seed();

    // votes > 5 and (user_id = bob or title = 'beta'): only Gamma
    List<String> grouped = posts().whereGt("votes", 5)
        .whereGroup(g -> g.whereEq("user_id", bob).orWhereEq("title", "beta"))
        .pluck(String.class, "title");
    // without the group: (votes > 5 and user_id = bob) or title = 'beta'
    List<String> flat = posts().whereGt("votes", 5).whereEq("user_id", bob)
        .orWhereEq("title", "beta").orderBy("id").pluck(String.class, "title");
    List<String> orGroup = posts().whereEq("title", "delta")
        .orWhereGroup(g -> g.whereGt("votes", 5).whereEq("user_id", ann))
        .orderBy("id").pluck(String.class, "title");

    assertThat(grouped).containsExactly("Gamma");
    assertThat(flat).containsExactly("beta", "Gamma");
    assertThat(orGroup).containsExactly("Alpha", "delta");
  }

  @Test
  void filtersWithEachWhereForm() {
    seed();

    assertThat(titles(posts().whereIn("votes", List.of(10, 0)))).containsExactly("Alpha", "delta");
    assertThat(titles(posts().whereNotIn("votes", List.of(10, 0))))
        .containsExactly("beta", "Gamma");
    assertThat(titles(posts().whereIn("votes", List.of()))).isEmpty();
    assertThat(titles(posts().whereNotIn("votes", List.of()))).hasSize(4);
    assertThat(titles(posts().whereBetween("votes", 3, 7))).containsExactly("beta", "Gamma");
    assertThat(titles(posts().whereNull("user_id"))).containsExactly("delta");
    assertThat(titles(posts().whereNotNull("user_id"))).hasSize(3);
    assertThat(titles(posts().whereNe("votes", 10).whereLe("votes", 3).orWhereGe("votes", 10)))
        .containsExactly("Alpha", "beta", "delta");
    assertThat(titles(posts().whereLt("votes", 3).orWhereEq("votes", 7)))
        .containsExactly("Gamma", "delta");
    assertThat(titles(posts().whereColumn("votes", ">", "id")))
        .containsExactly("Alpha", "beta", "Gamma");
    assertThat(titles(posts().whereRaw("length(title) = ?", 4).orWhereRaw("votes = ?", 7)))
        .containsExactly("beta", "Gamma");
    assertThat(titles(posts().whereRaw("votes in (?)", DB.in(List.of(3, 7)))))
        .containsExactly("beta", "Gamma");
    assertThat(titles(posts().where("title", "not like", "%a"))).isEmpty();
    assertThat(titles(posts().whereEq("votes", DB.raw("? + ?", 5, 5)))).containsExactly("Alpha");
  }

  private static List<String> titles(Query query) {
    return query.orderBy("id").pluck(String.class, "title");
  }

  @Test
  void matchesLikeWithOrWithoutCase() {
    seed();

    assertThat(titles(posts().whereLike("title", "a%"))).containsExactly("Alpha");
    assertThat(titles(posts().whereLike("title", "a%", true))).isEmpty();
    assertThat(titles(posts().whereLike("title", "A%", true))).containsExactly("Alpha");
    assertThat(titles(posts().whereLike("title", "_eta", true))).containsExactly("beta");
    assertThat(titles(posts().whereNotLike("title", "%a"))).isEmpty();
    assertThat(titles(posts().whereNotLike("title", "%A", true))).hasSize(4);
    assertThat(titles(posts().whereNotLike("title", "g%", true))).hasSize(4);
    assertThat(titles(posts().whereNotLike("title", "g%")))
        .containsExactly("Alpha", "beta", "delta");
  }

  @Test
  void treatsGlobCharactersInCaseSensitivePatternsLiterally() {
    Queries.post(db, null, "a*b", 0);
    Queries.post(db, null, "aXb", 0);
    Queries.post(db, null, "[x]?", 0);

    assertThat(titles(posts().whereLike("title", "a*b", true))).containsExactly("a*b");
    assertThat(titles(posts().whereLike("title", "a_b", true))).containsExactly("a*b", "aXb");
    assertThat(titles(posts().whereLike("title", "[x]?", true))).containsExactly("[x]?");
    assertThat(titles(posts().whereLike("title", "[%", true))).containsExactly("[x]?");
  }

  @Test
  void appliesWhenOnlyWhenTheConditionHolds() {
    seed();
    String search = null;

    assertThat(posts().when(search != null, q -> q.whereEq("title", search)).count()).isEqualTo(4);
    assertThat(posts().when(true, q -> q.whereGt("votes", 5)).count()).isEqualTo(2);
  }

  @Test
  void selectsColumnsAliasesAndDistinctRows() {
    seed();

    List<Row> rows = posts().select("title as name", "posts.votes").orderBy("id").limit(1)
        .get(Row.class);
    List<Long> users = posts().distinct().select("user_id").whereNotNull("user_id")
        .orderBy("user_id").pluck(Long.class, "user_id");

    assertThat(rows.getFirst().string("name")).isEqualTo("Alpha");
    assertThat(rows.getFirst().intValue("votes")).isEqualTo(10);
    assertThat(users).containsExactly(ann, bob);
    assertThat(posts().selectRaw("votes * ? as doubled", 2).orderBy("id")
        .get(row -> row.intValue("doubled"))).containsExactly(20, 6, 14, 0);
  }

  @Test
  void ordersLimitsAndPages() {
    seed();

    assertThat(titles(posts().reorder())).hasSize(4);
    assertThat(posts().orderByDesc("votes").pluck(String.class, "title"))
        .containsExactly("Alpha", "Gamma", "beta", "delta");
    assertThat(posts().latest("votes").limit(1).value(String.class, "title")).isEqualTo("Alpha");
    assertThat(posts().oldest("votes").limit(1).value(String.class, "title")).isEqualTo("delta");
    assertThat(posts().orderBy("id").forPage(2, 3).pluck(String.class, "title"))
        .containsExactly("delta");
    assertThat(posts().orderBy("id").offset(1).limit(2).pluck(String.class, "title"))
        .containsExactly("beta", "Gamma");
    assertThat(posts().orderBy("id").offset(3).pluck(String.class, "title"))
        .containsExactly("delta");
    assertThat(posts().orderByRaw("abs(votes - ?)", 6).pluck(String.class, "title").getFirst())
        .isEqualTo("Gamma");
    assertThat(posts().inRandomOrder().pluck(String.class, "title")).hasSize(4);
    assertThat(posts().orderBy("votes").reorder().orderByDesc("id").limit(1)
        .value(String.class, "title")).isEqualTo("delta");
  }

  @Test
  void groupsAndFiltersGroups() {
    seed();

    List<Row> rows = posts().select("user_id").selectRaw("sum(votes) as total")
        .whereNotNull("user_id").groupBy("user_id").having("total", ">", 7)
        .get(Row.class);
    List<Long> raw = posts().select("user_id").groupBy("user_id")
        .havingRaw("count(*) > ?", 1).pluck(Long.class, "user_id");

    assertThat(rows).hasSize(1);
    assertThat(rows.getFirst().longValue("user_id")).isEqualTo(ann);
    assertThat(rows.getFirst().intValue("total")).isEqualTo(13);
    assertThat(raw).containsExactly(ann);
  }

  @Test
  void joinsTables() {
    seed();

    List<PostWithAuthor> inner = posts().select("posts.title", "users.name")
        .join("users", "users.id", "=", "posts.user_id").orderBy("posts.id")
        .get(PostWithAuthor.class);
    List<PostWithAuthor> left = Query.table(db, "posts as p").select("p.title", "u.name")
        .leftJoin("users as u", "u.id", "=", "p.user_id").orderBy("p.id")
        .get(PostWithAuthor.class);
    List<PostWithAuthor> right = posts().select("posts.title", "users.name")
        .rightJoin("users", "users.id", "=", "posts.user_id").whereEq("users.id", bob)
        .get(PostWithAuthor.class);

    assertThat(inner).containsExactly(new PostWithAuthor("Alpha", "Ann"),
        new PostWithAuthor("beta", "Ann"), new PostWithAuthor("Gamma", "Bob"));
    assertThat(left).hasSize(4).last().isEqualTo(new PostWithAuthor("delta", null));
    assertThat(right).containsExactly(new PostWithAuthor("Gamma", "Bob"));
    assertThat(posts().crossJoin("users").count()).isEqualTo(8);
  }

  @Test
  void firstFindSoleAndValueAnswer404WhenNothingMatches() {
    for (Runnable call : List.<Runnable>of(
        () -> posts().first(PostRow.class),
        () -> posts().find(PostRow.class, 99),
        () -> posts().sole(PostRow.class),
        () -> posts().value(String.class, "title"))) {
      assertThatThrownBy(call::run)
          .isInstanceOf(NotFoundException.class)
          .isInstanceOf(HttpException.class)
          .satisfies(e -> assertThat(((HttpException) e).status()).isEqualTo(404));
    }
  }

  @Test
  void readsSingleRows() {
    seed();
    long gamma = posts().whereEq("title", "Gamma").value(Long.class, "id");

    String first = posts().orderBy("id").first(row -> row.string("title"));
    Integer found = Query.table(db, "posts as p").find(row -> row.intValue("votes"), gamma);
    String sole = posts().whereEq("votes", 3).sole(row -> row.string("title"));
    Long nullable =
        posts().whereEq("title", "delta").value(row -> row.get(0, Long.class), "user_id");

    assertThat(posts().orderByDesc("votes").first(PostRow.class).title()).isEqualTo("Alpha");
    assertThat(first).isEqualTo("Alpha");
    assertThat(posts().find(PostRow.class, gamma).title()).isEqualTo("Gamma");
    assertThat(found).isEqualTo(7);
    assertThat(posts().whereEq("votes", 3).sole(PostRow.class).title()).isEqualTo("beta");
    assertThat(sole).isEqualTo("beta");
    assertThat(nullable).isNull();
    assertThatThrownBy(() -> posts().whereGt("votes", 5).sole(PostRow.class))
        .isInstanceOf(MultipleRowsException.class);
  }

  @Test
  void plucksOneColumnAndChecksExistence() {
    seed();

    assertThat(posts().whereNotNull("user_id").orderBy("title").pluck(String.class, "title"))
        .containsExactly("Alpha", "Gamma", "beta");
    assertThat(posts().orderBy("id").pluck(row -> row.get(0, Long.class), "user_id"))
        .containsExactly(ann, ann, bob, null);
    assertThat(posts().whereEq("title", "beta").exists()).isTrue();
    assertThat(posts().whereEq("title", "nope").exists()).isFalse();
  }

  @Test
  void aggregatesEmptyTables() {
    assertThat(posts().count()).isZero();
    assertThat(posts().countDistinct("user_id")).isZero();
    assertThat(posts().sum(Long.class, "votes")).isZero();
    assertThat(posts().sum(BigDecimal.class, "rating")).isEqualByComparingTo("0");
    assertThat(posts().avg(Double.class, "votes")).isNull();
    assertThat(posts().min(Integer.class, "votes")).isNull();
    assertThat(posts().max(String.class, "title")).isNull();
    assertThat(posts().select("user_id").groupBy("user_id").count()).isZero();
  }

  @Test
  void aggregatesMatchingRowsIgnoringOrderAndLimit() {
    seed();

    assertThat(posts().count()).isEqualTo(4);
    assertThat(posts().whereGt("votes", 2).orderBy("title").limit(1).count()).isEqualTo(3);
    assertThat(posts().countDistinct("user_id")).isEqualTo(2);
    assertThat(posts().sum(Long.class, "votes")).isEqualTo(20);
    assertThat(posts().whereNotNull("user_id").avg(Double.class, "votes")).isEqualTo(20.0 / 3);
    assertThat(posts().min(Integer.class, "votes")).isZero();
    assertThat(posts().max(Integer.class, "votes")).isEqualTo(10);
    assertThat(posts().max(String.class, "title")).isEqualTo("delta");
    assertThat(posts().select("user_id").groupBy("user_id").count()).isEqualTo(3);
    assertThat(posts().distinct().select("user_id").count()).isEqualTo(3);
    assertThat(posts().lockForUpdate().sharedLock().count()).isEqualTo(4);
  }

  @Test
  void runsLockedQueriesOnSqliteWithoutALockClause() throws Exception {
    seed();

    db.transaction(() -> {
      assertThat(posts().whereEq("title", "beta").lockForUpdate().first(PostRow.class).votes())
          .isEqualTo(3);
      assertThat(posts().sharedLock().get(PostRow.class)).hasSize(4);
    });
  }
}
