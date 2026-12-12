package io.belac.larajava.database.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.belac.larajava.database.DB;
import io.belac.larajava.database.MultipleRowsException;
import io.belac.larajava.database.NotFoundException;
import io.belac.larajava.database.Values;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ModelQueryTest {

  private static final Instant PUBLISHED = Instant.parse("2026-12-01T00:00:00Z");

  private ModelTestDb t;

  @BeforeEach
  void open() throws Exception {
    t = ModelTestDb.open();
    t.run(() -> {
      post(1, "Alpha", PostStatus.PUBLISHED, 12, PUBLISHED);
      t.clock.advance(Duration.ofMinutes(1));
      post(1, "Beta", PostStatus.DRAFT, 3, null);
      t.clock.advance(Duration.ofMinutes(1));
      post(2, "Gamma", PostStatus.PUBLISHED, 7, PUBLISHED.plusSeconds(60));
      t.clock.advance(Duration.ofMinutes(1));
      post(2, "delta", PostStatus.ARCHIVED, 20, null);
    });
  }

  @AfterEach
  void close() {
    t.close();
  }

  private static void post(
      long userId, String title, PostStatus status, long votes, Instant publishedAt) {
    Models.create(Post.class, Values.of(Post_.USER_ID, userId, Post_.TITLE, title,
        Post_.STATUS, status, Post_.VOTES, votes, Post_.PUBLISHED_AT, publishedAt));
  }

  private List<String> titles(ModelQuery<Post> query) {
    List<String> titles = new ArrayList<>();
    for (Post post : query.get()) {
      titles.add(post.title());
    }
    return titles;
  }

  private static ModelQuery<Post> posts() {
    return Models.query(Post.class);
  }

  // ---- where family ----------------------------------------------------------------------

  @Test
  void whereMethodsFilterByModelColumns() throws Exception {
    t.run(() -> {
      assertThat(titles(posts().whereEq(Post_.USER_ID, 1).orderBy(Post_.ID)))
          .containsExactly("Alpha", "Beta");
      assertThat(titles(posts().where(Post_.VOTES, ">", 5).orderBy(Post_.VOTES)))
          .containsExactly("Gamma", "Alpha", "delta");
      assertThat(titles(posts().whereNe(Post_.STATUS, PostStatus.PUBLISHED).orderBy(Post_.ID)))
          .containsExactly("Beta", "delta");
      assertThat(titles(posts().whereLt(Post_.VOTES, 7))).containsExactly("Beta");
      assertThat(titles(posts().whereLe(Post_.VOTES, 7).orderBy(Post_.ID)))
          .containsExactly("Beta", "Gamma");
      assertThat(titles(posts().whereGt(Post_.VOTES, 12))).containsExactly("delta");
      assertThat(titles(posts().whereGe(Post_.VOTES, 12).orderBy(Post_.ID)))
          .containsExactly("Alpha", "delta");
      assertThat(titles(posts().whereEq(Post_.VOTES, 3).orWhereEq(Post_.VOTES, 7)
          .orWhereGt(Post_.VOTES, 19).orderBy(Post_.ID)))
          .containsExactly("Beta", "Gamma", "delta");
      assertThat(titles(posts().whereEq(Post_.VOTES, 0).orWhere(Post_.TITLE, "=", "Beta")
          .orWhereNe(Post_.USER_ID, 1).orderBy(Post_.ID)))
          .containsExactly("Beta", "Gamma", "delta");
      assertThat(titles(posts().whereEq(Post_.VOTES, 0).orWhereLt(Post_.VOTES, 4)
          .orWhereLe(Post_.VOTES, 3).orWhereGe(Post_.VOTES, 20).orderBy(Post_.ID)))
          .containsExactly("Beta", "delta");
      assertThat(titles(posts().whereNull(Post_.PUBLISHED_AT).orderBy(Post_.ID)))
          .containsExactly("Beta", "delta");
      assertThat(titles(posts().whereNotNull(Post_.PUBLISHED_AT).orderBy(Post_.ID)))
          .containsExactly("Alpha", "Gamma");
      assertThat(titles(posts().whereIn(Post_.TITLE, List.of("Beta", "Gamma")).orderBy(Post_.ID)))
          .containsExactly("Beta", "Gamma");
      assertThat(titles(posts().whereNotIn(Post_.VOTES, List.of(3, 7, 12))))
          .containsExactly("delta");
      assertThat(titles(posts().whereBetween(Post_.VOTES, 5, 15).orderBy(Post_.ID)))
          .containsExactly("Alpha", "Gamma");
      assertThat(titles(posts().whereLike(Post_.TITLE, "%ELTA").orderBy(Post_.ID)))
          .containsExactly("delta");
      assertThat(titles(posts().whereLike(Post_.TITLE, "%ELTA", true))).isEmpty();
      assertThat(titles(posts().whereNotLike(Post_.TITLE, "%a").orderBy(Post_.ID))).isEmpty();
      assertThat(titles(posts().whereNotLike(Post_.TITLE, "%A", true).orderBy(Post_.ID)))
          .containsExactly("Alpha", "Beta", "Gamma", "delta");
      assertThat(titles(posts().whereColumn(Post_.CREATED_AT, "=", Post_.UPDATED_AT)))
          .hasSize(4);
      assertThat(titles(posts().whereEq("posts.title", "Beta"))).containsExactly("Beta");
    });
  }

  @Test
  void whereGroupsNestConditionsWithChecking() throws Exception {
    t.run(() -> {
      assertThat(titles(posts().whereEq(Post_.USER_ID, 2)
          .whereGroup(q -> q.whereEq(Post_.VOTES, 7).orWhereEq(Post_.VOTES, 20))
          .orderBy(Post_.ID)))
          .containsExactly("Gamma", "delta");
      assertThat(titles(posts().whereEq(Post_.TITLE, "Alpha")
          .orWhereGroup(q -> q.whereEq(Post_.USER_ID, 2).whereGt(Post_.VOTES, 10))
          .orderBy(Post_.ID)))
          .containsExactly("Alpha", "delta");
      assertThatThrownBy(() -> posts().whereGroup(q -> q.whereEq("nope", 1)))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessage("Post has no column 'nope'");
    });
  }

  @Test
  void rawConditionsAndOrdersAreNotChecked() throws Exception {
    t.run(() -> {
      assertThat(titles(posts().whereRaw("votes % ? = 0", 2).orWhereRaw("title = ?", "Gamma")
          .orderByRaw("votes desc")))
          .containsExactly("delta", "Alpha", "Gamma");
    });
  }

  @Test
  void everyColumnArgumentIsCheckedBeforeAnySql() throws Exception {
    List<Consumer<ModelQuery<Post>>> calls = List.of(
        q -> q.where("nope", "=", 1), q -> q.orWhere("nope", "=", 1),
        q -> q.whereEq("nope", 1), q -> q.whereNe("nope", 1), q -> q.whereLt("nope", 1),
        q -> q.whereLe("nope", 1), q -> q.whereGt("nope", 1), q -> q.whereGe("nope", 1),
        q -> q.orWhereEq("nope", 1), q -> q.orWhereNe("nope", 1), q -> q.orWhereLt("nope", 1),
        q -> q.orWhereLe("nope", 1), q -> q.orWhereGt("nope", 1), q -> q.orWhereGe("nope", 1),
        q -> q.whereLike("nope", "x"), q -> q.whereLike("nope", "x", true),
        q -> q.whereNotLike("nope", "x"), q -> q.whereNotLike("nope", "x", true),
        q -> q.whereNull("nope"), q -> q.whereNotNull("nope"),
        q -> q.whereIn("nope", List.of(1)), q -> q.whereNotIn("nope", List.of(1)),
        q -> q.whereBetween("nope", 1, 2), q -> q.whereColumn("nope", "=", Post_.ID),
        q -> q.whereColumn(Post_.ID, "=", "nope"), q -> q.orderBy("nope"),
        q -> q.orderByDesc("nope"), q -> q.latest("nope"), q -> q.oldest("nope"),
        q -> q.join("users", "nope", "=", "users.id"),
        q -> q.leftJoin("users", "nope", "=", "users.id"),
        q -> q.pluck(String.class, "nope"), q -> q.value(String.class, "nope"),
        q -> q.sum(Long.class, "nope"), q -> q.avg(Double.class, "nope"),
        q -> q.min(Long.class, "nope"), q -> q.max(Long.class, "nope"),
        q -> q.update(Values.of("nope", 1)), q -> q.whereEq("user", 1),
        q -> q.whereEq("commentsCount", 1), q -> q.whereEq("users.id", 1),
        q -> q.whereEq("posts.nope", 1));
    t.run(() -> {
      Captured<Object> run = ModelQueryLog.capture(() -> {
        for (Consumer<ModelQuery<Post>> call : calls) {
          assertThatThrownBy(() -> call.accept(posts()))
              .isInstanceOf(IllegalArgumentException.class)
              .hasMessageStartingWith("Post has no column '");
        }
        return null;
      });
      assertThat(run.statements()).isEmpty();
      assertThat(Models.query(Post.class).count()).isEqualTo(4);
    });
  }

  @Test
  void latestAndOldestWithoutAColumnNeedACreatedAtColumn() throws Exception {
    t.run(() -> {
      assertThat(titles(posts().latest())).containsExactly("delta", "Gamma", "Beta", "Alpha");
      assertThat(titles(posts().oldest())).containsExactly("Alpha", "Beta", "Gamma", "delta");
      assertThatThrownBy(() -> Models.query(Tag.class).latest())
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("Tag has no createdAt column");
    });
  }

  // ---- scopes, when ----------------------------------------------------------------------

  @Test
  void scopesAndWhenApplyQueryFunctions() throws Exception {
    t.run(() -> {
      assertThat(titles(posts().scope(PostScopes::published).orderBy(Post_.ID)))
          .containsExactly("Alpha", "Gamma");
      assertThat(titles(posts().scope(PostScopes::published).scope(PostScopes::popular)))
          .containsExactly("Alpha");
      assertThat(titles(posts().when(true, PostScopes::popular).orderBy(Post_.ID)))
          .containsExactly("Alpha", "delta");
      assertThat(titles(posts().when(false, PostScopes::popular))).hasSize(4);
    });
  }

  // ---- order, limit, joins ---------------------------------------------------------------

  @Test
  void orderingAndPaging() throws Exception {
    t.run(() -> {
      assertThat(titles(posts().orderByDesc(Post_.VOTES).limit(2)))
          .containsExactly("delta", "Alpha");
      assertThat(titles(posts().orderBy(Post_.VOTES).offset(1).limit(2)))
          .containsExactly("Gamma", "Alpha");
      assertThat(titles(posts().orderBy(Post_.ID).forPage(2, 3))).containsExactly("delta");
      assertThat(titles(posts().latest(Post_.VOTES).reorder().oldest(Post_.ID)))
          .containsExactly("Alpha", "Beta", "Gamma", "delta");
      assertThat(titles(posts().inRandomOrder())).hasSize(4);
      assertThat(titles(posts().lockForUpdate().sharedLock())).hasSize(4);
    });
  }

  @Test
  void joinsKeepMappingTheModelColumns() throws Exception {
    t.run(() -> {
      DB.table("users").insert(
          Values.of("id", 1, "name", "Ada", "email", "a", "created_at", Instant.EPOCH,
              "updated_at", Instant.EPOCH),
          Values.of("id", 2, "name", "Bob", "email", "b", "created_at", Instant.EPOCH,
              "updated_at", Instant.EPOCH));
      List<Post> byAda = posts()
          .join("users", Post_.USER_ID, "=", "users.id")
          .whereColumn("users.name", "=", "users.name")
          .whereRaw("users.name = ?", "Ada")
          .orderBy(Post_.ID)
          .get();
      assertThat(byAda).extracting(Post::title).containsExactly("Alpha", "Beta");
      assertThat(byAda.getFirst().id()).isEqualTo(1);
      assertThat(posts().leftJoin("users", "posts.user_id", "=", "users.id").count())
          .isEqualTo(4);
    });
  }

  // ---- terminals -------------------------------------------------------------------------

  @Test
  void singleRowTerminalsThrowNotFound() throws Exception {
    t.run(() -> {
      assertThat(posts().orderBy(Post_.ID).first().title()).isEqualTo("Alpha");
      assertThat(posts().find(3).title()).isEqualTo("Gamma");
      assertThat(posts().whereEq(Post_.TITLE, "Beta").sole().id()).isEqualTo(2);
      assertThatThrownBy(() -> posts().whereEq(Post_.VOTES, -1).first())
          .isInstanceOf(NotFoundException.class);
      assertThatThrownBy(() -> posts().find(99)).isInstanceOf(NotFoundException.class);
      assertThatThrownBy(() -> posts().whereEq(Post_.VOTES, -1).sole())
          .isInstanceOf(NotFoundException.class);
      assertThatThrownBy(() -> posts().sole()).isInstanceOf(MultipleRowsException.class);
      assertThat(posts().whereEq(Post_.VOTES, -1).get()).isEmpty();
    });
  }

  @Test
  void columnAndAggregateTerminals() throws Exception {
    t.run(() -> {
      assertThat(posts().orderBy(Post_.ID).pluck(String.class, Post_.TITLE))
          .containsExactly("Alpha", "Beta", "Gamma", "delta");
      assertThat(posts().orderByDesc(Post_.VOTES).value(String.class, Post_.TITLE))
          .isEqualTo("delta");
      assertThat(posts().count()).isEqualTo(4);
      assertThat(posts().whereEq(Post_.USER_ID, 1).count()).isEqualTo(2);
      assertThat(posts().whereEq(Post_.USER_ID, 3).exists()).isFalse();
      assertThat(posts().exists()).isTrue();
      assertThat(posts().sum(Long.class, Post_.VOTES)).isEqualTo(42L);
      assertThat(posts().avg(Double.class, Post_.VOTES)).isEqualTo(10.5);
      assertThat(posts().min(Long.class, Post_.VOTES)).isEqualTo(3L);
      assertThat(posts().max(Long.class, Post_.VOTES)).isEqualTo(20L);
      assertThat(posts().whereEq(Post_.USER_ID, 3).max(Long.class, Post_.VOTES)).isNull();
    });
  }

  @Test
  void chunkByIdAndLazyByIdPageThroughModels() throws Exception {
    t.run(() -> {
      List<List<String>> pages = new ArrayList<>();
      posts().chunkById(3, page -> pages.add(page.stream().map(Post::title).toList()));
      assertThat(pages).containsExactly(List.of("Alpha", "Beta", "Gamma"), List.of("delta"));

      try (var stream = posts().whereEq(Post_.USER_ID, 2).lazyById(1)) {
        assertThat(stream.map(Post::title).toList()).containsExactly("Gamma", "delta");
      }
      assertThatThrownBy(() -> posts().with("user").lazyById(10))
          .isInstanceOf(UnsupportedOperationException.class);
    });
  }

  @Test
  void bulkUpdateAndDeleteReturnRowsAndRefreshUpdatedAt() throws Exception {
    t.run(() -> {
      t.clock.advance(Duration.ofHours(1));
      Instant later = ModelTestDb.START.plus(Duration.ofMinutes(3)).plus(Duration.ofHours(1))
          .truncatedTo(ChronoUnit.MICROS);
      assertThat(posts().whereEq(Post_.USER_ID, 1).update(Values.of(Post_.BODY, "x")))
          .isEqualTo(2);
      assertThat(posts().whereEq(Post_.BODY, "x").pluck(Instant.class, Post_.UPDATED_AT))
          .containsOnly(later);
      assertThat(posts().whereNull(Post_.BODY).delete()).isEqualTo(2);
      assertThat(posts().count()).isEqualTo(2);
    });
  }

  @Test
  void theLogRecordsTheExactSqlOfAggregatesWritesAndEveryChunkPage() throws Exception {
    String columns = String.join(", ",
        Post_.META.columns().stream().map(c -> "\"posts\".\"" + c + "\"").toList());
    t.run(() -> {
      Captured<Object> run = ModelQueryLog.capture(() -> {
        posts().whereEq(Post_.USER_ID, 1).count();
        posts().sum(Long.class, Post_.VOTES);
        posts().whereEq(Post_.USER_ID, 1).update(Values.of(Post_.BODY, "x"));
        posts().chunkById(3, page -> { });
        posts().whereNull(Post_.BODY).delete();
        return null;
      });
      assertThat(run.statements()).containsExactly(
          "select count(*) as \"aggregate\" from \"posts\" where \"posts\".\"user_id\" = ?",
          "select coalesce(sum(\"posts\".\"votes\"), 0) as \"aggregate\" from \"posts\"",
          "update \"posts\" set \"body\" = ?, \"updated_at\" = ?"
              + " where \"posts\".\"user_id\" = ?",
          "select " + columns + " from \"posts\" order by \"posts\".\"id\" asc limit ?",
          "select " + columns + " from \"posts\" where \"posts\".\"id\" > ?"
              + " order by \"posts\".\"id\" asc limit ?",
          "delete from \"posts\" where \"posts\".\"body\" is null");
    });
  }

  @Test
  void findUsesTheModelsKeyColumnForAUuidKey() throws Exception {
    UUID id = UUID.fromString("01937a1e-7c00-7000-8000-000000000001");
    t.run(() -> {
      DB.table("personal_access_tokens").insert(Values.of("id", id, "user_id", 1, "name", "ci",
          "secret", new byte[] {1}, "uses", 0, "weight", 1.0));
      Captured<ApiToken> run =
          ModelQueryLog.capture(() -> Models.query(ApiToken.class).find(id));
      assertThat(run.result().name()).isEqualTo("ci");
      assertThat(run.statements().getFirst())
          .endsWith(" from \"personal_access_tokens\" where \"personal_access_tokens\".\"id\" = ?"
              + " limit ?");
      assertThat(Models.find(ApiToken.class, id).id()).isEqualTo(id);
      assertThatThrownBy(() -> Models.query(ApiToken.class).find(UUID.randomUUID()))
          .isInstanceOf(NotFoundException.class);
    });
  }

  @Test
  void toSqlSelectsEveryModelColumnQualified() throws Exception {
    t.run(() -> {
      String sql = posts().whereEq(Post_.TITLE, "x").toSql().sql();
      assertThat(sql).startsWith("select \"posts\".\"id\", \"posts\".\"user_id\"")
          .contains("where \"posts\".\"title\" = ?");
      assertThat(posts().meta()).isSameAs(Post_.META);
    });
  }
}
