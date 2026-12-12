package io.belac.larajava.database.query;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.belac.larajava.database.Database;
import io.belac.larajava.database.TestDatabase;
import io.belac.larajava.database.Values;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class QueryChunkTest {

  private TestDatabase test;
  private Database db;

  @BeforeEach
  void open() {
    test = Queries.open();
    db = test.db();
    Values[] rows = new Values[25];
    for (int i = 0; i < rows.length; i++) {
      rows[i] = Values.of("title", "post " + (i + 1), "votes", i % 3);
    }
    Query.table(db, "posts").insert(rows);
  }

  @AfterEach
  void close() {
    test.close();
  }

  private Query posts() {
    return Query.table(db, "posts");
  }

  @Test
  void chunkByIdHandsOverEveryRowInPagesByKey() {
    List<Integer> sizes = new ArrayList<>();
    List<Long> ids = new ArrayList<>();

    posts().orderByDesc("title").limit(3).chunkById(PostRow.class, 10, "id", page -> {
      sizes.add(page.size());
      page.forEach(p -> ids.add(p.id()));
    });

    assertThat(sizes).containsExactly(10, 10, 5);
    assertThat(ids).hasSize(25).isSorted().doesNotHaveDuplicates();
  }

  @Test
  void chunkByIdKeepsTheWheresAndTheirOrs() {
    List<String> titles = new ArrayList<>();

    posts().whereEq("votes", 0).orWhereEq("votes", 1)
        .chunkById(row -> row.string("title"), 4, "posts.id", titles::addAll);

    assertThat(titles).hasSize(17).contains("post 1", "post 2").doesNotContain("post 3");
  }

  @Test
  void chunkByIdIsNotShiftedByRowsTheActionDeletes() {
    List<Integer> sizes = new ArrayList<>();

    posts().chunkById(PostRow.class, 10, "id", page -> {
      sizes.add(page.size());
      posts().whereIn("id", page.stream().map(PostRow::id).toList()).delete();
    });

    assertThat(sizes).containsExactly(10, 10, 5);
    assertThat(posts().count()).isZero();
  }

  @Test
  void chunkByIdStopsAfterAnExactlyFullLastPage() {
    List<Integer> sizes = new ArrayList<>();

    posts().chunkById(PostRow.class, 5, "id", page -> sizes.add(page.size()));
    posts().whereGt("id", 100).chunkById(PostRow.class, 5, "id", page -> sizes.add(-1));

    assertThat(sizes).containsExactly(5, 5, 5, 5, 5);
  }

  @Test
  void chunkByIdNeedsTheKeyAmongTheSelectedColumns() {
    assertThatThrownBy(() -> posts().select("title")
            .chunkById(String.class, 10, "id", page -> { }))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("'id'");
    assertThatThrownBy(() -> posts().chunkById(PostRow.class, 0, "id", page -> { }))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void lazyByIdStreamsEveryRowReadingPagesOnlyWhenNeeded() {
    List<Long> all;
    try (Stream<PostRow> stream = posts().lazyById(PostRow.class, 7, "id")) {
      all = stream.map(PostRow::id).toList();
    }
    List<String> firstThree = posts().whereEq("votes", 2)
        .lazyById(row -> row.string("title"), 2, "id").limit(3).toList();

    assertThat(all).hasSize(25).isSorted().doesNotHaveDuplicates();
    assertThat(firstThree).containsExactly("post 3", "post 6", "post 9");
    assertThat(posts().whereGt("id", 100).lazyById(PostRow.class, 5, "id")).isEmpty();
  }
}
