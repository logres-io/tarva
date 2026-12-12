package io.belac.larajava.database.pagination;

import static org.assertj.core.api.Assertions.assertThat;

import io.belac.larajava.database.Database;
import io.belac.larajava.database.TestDatabase;
import io.belac.larajava.database.Values;
import io.belac.larajava.database.query.Query;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class QueryPaginationTest {

  private TestDatabase test;
  private Database db;
  private final List<String> statements = new ArrayList<>();

  @BeforeEach
  void open() {
    test = TestDatabase.open(Map.of("APP_URL", "https://example.com"));
    db = test.db();
    db.unprepared("create table posts (id integer primary key, user_id integer not null, "
        + "title text not null)");
  }

  @AfterEach
  void close() {
    test.close();
  }

  private void seed(int rows) {
    Values[] values = new Values[rows];
    for (int i = 0; i < rows; i++) {
      values[i] = Values.of("id", i + 1, "user_id", i % 3, "title", "p" + (i + 1));
    }
    db.table("posts").insert(values);
  }

  /// A query on posts by id whose statements go to [#statements].
  private Query posts() {
    return db.table("posts").orderBy("id").onStatement(statements::add);
  }

  private static List<String> titles(List<PostRow> rows) {
    return rows.stream().map(PostRow::title).toList();
  }

  @Test
  void anEmptyTableRunsOnlyTheCount() {
    Paginator<PostRow> page = posts().paginate(PostRow.class, Page.of(1, 10));

    assertThat(page.items()).isEmpty();
    assertThat(page.total()).isZero();
    assertThat(page.lastPage()).isEqualTo(1);
    assertThat(page.from()).isNull();
    assertThat(page.to()).isNull();
    assertThat(page.hasMorePages()).isFalse();
    assertThat(statements).containsExactly("select count(*) as \"aggregate\" from \"posts\"");
  }

  @Test
  void aFullLastPageOfAnExactMultiple() throws Exception {
    seed(30);
    // Inside the app, so the URLs start at APP_URL.
    Paginator<PostRow> page =
        test.app().call(() -> posts().paginate(PostRow.class, Page.of(3, 10)));

    assertThat(titles(page.items())).hasSize(10).startsWith("p21").endsWith("p30");
    assertThat(page.total()).isEqualTo(30);
    assertThat(page.lastPage()).isEqualTo(3);
    assertThat(page.from()).isEqualTo(21L);
    assertThat(page.to()).isEqualTo(30L);
    assertThat(page.hasMorePages()).isFalse();
    assertThat(page.nextPageUrl()).isNull();
    assertThat(page.previousPageUrl()).isEqualTo("https://example.com?page=2");
    assertThat(statements).containsExactly(
        "select count(*) as \"aggregate\" from \"posts\"",
        "select * from \"posts\" order by \"id\" asc limit ? offset ?");
  }

  @Test
  void aPartialLastPage() throws Exception {
    seed(25);
    Paginator<PostRow> page = posts().paginate(PostRow.class, Page.of(3, 10));

    assertThat(titles(page.items())).containsExactly("p21", "p22", "p23", "p24", "p25");
    assertThat(page.lastPage()).isEqualTo(3);
    assertThat(page.to()).isEqualTo(25L);
    Paginator<PostRow> first =
        test.app().call(() -> posts().paginate(PostRow.class, Page.of(1, 10)));
    assertThat(first.hasMorePages()).isTrue();
    assertThat(first.nextPageUrl()).isEqualTo("https://example.com?page=2");
  }

  @Test
  void aPageBeyondTheEndIsEmptyAndRunsOnlyTheCount() {
    seed(25);
    Paginator<PostRow> page = posts().paginate(PostRow.class, Page.of(4, 10));

    assertThat(page.items()).isEmpty();
    assertThat(page.total()).isEqualTo(25);
    assertThat(page.currentPage()).isEqualTo(4);
    assertThat(page.from()).isNull();
    assertThat(statements).hasSize(1);
  }

  @Test
  void theCountHonoursGroupingAndTheQueryKeepsItsOwnLimit() {
    seed(10);
    Query grouped = db.table("posts").select("user_id").groupBy("user_id").orderBy("user_id")
        .limit(1).onStatement(statements::add);
    Paginator<Long> page = grouped.paginate(Long.class, Page.of(1, 2));

    assertThat(page.total()).isEqualTo(3);
    assertThat(page.items()).containsExactly(0L, 1L);
    assertThat(statements.getFirst()).isEqualTo("select count(*) as \"aggregate\" from (select"
        + " \"user_id\" from \"posts\" group by \"user_id\") as \"aggregate_table\"");
    assertThat(grouped.toSql().sql()).endsWith(" limit ?");
    assertThat(grouped.toSql().args()).containsExactly(1);
  }

  @Test
  void simplePaginateReadsOneExtraRowInOneQuery() {
    seed(25);
    SimplePaginator<PostRow> first = posts().simplePaginate(PostRow.class, Page.of(1, 10));
    assertThat(titles(first.items())).hasSize(10).startsWith("p1").endsWith("p10");
    assertThat(first.hasMorePages()).isTrue();
    assertThat(statements).containsExactly(
        "select * from \"posts\" order by \"id\" asc limit ? offset ?");

    SimplePaginator<PostRow> last = posts().simplePaginate(PostRow.class, Page.of(3, 10));
    assertThat(titles(last.items())).containsExactly("p21", "p22", "p23", "p24", "p25");
    assertThat(last.hasMorePages()).isFalse();

    SimplePaginator<PostRow> exact = db.table("posts").where("id", "<=", 20).orderBy("id")
        .simplePaginate(PostRow.class, Page.of(2, 10));
    assertThat(exact.items()).hasSize(10);
    assertThat(exact.hasMorePages()).isFalse();

    SimplePaginator<PostRow> beyond = posts().simplePaginate(PostRow.class, Page.of(9, 10));
    assertThat(beyond.items()).isEmpty();
    assertThat(beyond.from()).isNull();
    assertThat(beyond.hasMorePages()).isFalse();
  }
}
