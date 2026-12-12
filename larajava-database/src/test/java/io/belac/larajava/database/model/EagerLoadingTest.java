package io.belac.larajava.database.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.belac.larajava.database.DB;
import io.belac.larajava.database.Values;
import io.belac.larajava.json.Json;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class EagerLoadingTest {

  private ModelTestDb t;

  @BeforeEach
  void open() throws Exception {
    t = ModelTestDb.open();
    t.run(Blog::seed);
  }

  @AfterEach
  void close() {
    t.close();
  }

  private static <T> Map<Long, T> byId(List<T> models, Function<T, Long> id) {
    return models.stream().collect(Collectors.toMap(id, m -> m));
  }

  private static List<String> names(List<Tag> tags) {
    return tags.stream().map(Tag::name).sorted().toList();
  }

  // ---- the four kinds --------------------------------------------------------------------

  @Test
  void belongsToLoadsTheOwnerInOneQuery() throws Exception {
    Captured<List<Post>> run = t.capture(() -> Models.query(Post.class).with("user").get());
    assertThat(run.statements()).hasSize(2);
    Map<Long, Post> posts = byId(run.result(), Post::id);
    assertThat(posts.get(1L).user().name()).isEqualTo("Ada");
    assertThat(posts.get(2L).user()).isSameAs(posts.get(1L).user());
    assertThat(posts.get(3L).user().name()).isEqualTo("Bob");
    assertThat(posts.get(1L).comments()).isNull();
  }

  @Test
  void hasOneLoadsTheModelOrNull() throws Exception {
    Captured<List<User>> run = t.capture(() -> Models.query(User.class).with("profile").get());
    assertThat(run.statements()).hasSize(2);
    Map<Long, User> users = byId(run.result(), User::id);
    assertThat(users.get(1L).profile().bio()).isEqualTo("Ada's");
    assertThat(users.get(2L).profile().bio()).isEqualTo("Bob's");
    assertThat(users.get(3L).profile()).isNull();
  }

  @Test
  void hasManyLoadsAListEmptyWhenThereAreNoRows() throws Exception {
    Captured<List<User>> run = t.capture(() -> Models.query(User.class).with("posts").get());
    assertThat(run.statements()).hasSize(2);
    Map<Long, User> users = byId(run.result(), User::id);
    assertThat(users.get(1L).posts()).extracting(Post::title)
        .containsExactlyInAnyOrder("Ada one", "Ada two");
    assertThat(users.get(3L).posts()).isEmpty();
    assertThatThrownBy(() -> users.get(1L).posts().add(users.get(1L).posts().getFirst()))
        .isInstanceOf(UnsupportedOperationException.class);
  }

  @Test
  void belongsToManyLoadsThroughThePivotInOneQuery() throws Exception {
    Captured<List<Post>> run = t.capture(() -> Models.query(Post.class).with("tags").get());
    assertThat(run.statements()).hasSize(2);
    assertThat(run.statements().get(1)).contains("join \"post_tag\"");
    Map<Long, Post> posts = byId(run.result(), Post::id);
    assertThat(names(posts.get(1L).tags())).containsExactly("java", "sql");
    assertThat(names(posts.get(3L).tags())).containsExactly("java");
    assertThat(posts.get(2L).tags()).isEmpty();
  }

  @Test
  void belongsToManyFollowsARenamedPivotBothWays() throws Exception {
    t.run(() -> {
      Map<Long, User> users = byId(Models.query(User.class).with("roles").get(), User::id);
      assertThat(users.get(1L).roles()).extracting(Role::name)
          .containsExactlyInAnyOrder("admin", "editor");
      assertThat(users.get(2L).roles()).extracting(Role::name).containsExactly("editor");
      assertThat(users.get(3L).roles()).isEmpty();
      Role editor = Models.query(Role.class).with("members").find(2);
      assertThat(editor.members()).extracting(User::name).containsExactlyInAnyOrder("Ada", "Bob");
    });
  }

  @Test
  void selfRelationsLoadParentsAndChildren() throws Exception {
    t.run(() -> {
      Map<Long, Category> all = byId(
          Models.query(Category.class).with("parent", "children").get(), Category::id);
      assertThat(all.get(1L).parent()).isNull();
      assertThat(all.get(1L).children()).extracting(Category::name)
          .containsExactlyInAnyOrder("a", "b");
      assertThat(all.get(4L).parent().name()).isEqualTo("a");
      assertThat(all.get(4L).children()).isEmpty();
    });
  }

  // ---- one query per level ---------------------------------------------------------------

  @Test
  void manyParentsAndRelationshipsRunOneQueryPerLevel() throws Exception {
    t.run(() -> {
      List<Values> rows = new ArrayList<>();
      for (long id = 10; id < 60; id++) {
        rows.add(Blog.post(id, 1 + id % 3, "Post " + id, null));
      }
      DB.table("posts").insert(rows.toArray(Values[]::new));
    });
    Captured<List<Post>> run = t.capture(() -> Models.query(Post.class)
        .with("user", "comments.writer", "tags")
        .withCount("comments")
        .get());

    assertThat(run.result()).hasSize(54);
    assertThat(run.statements()).hasSize(6);
    Map<Long, Post> posts = byId(run.result(), Post::id);
    Post first = posts.get(1L);
    assertThat(first.user().name()).isEqualTo("Ada");
    assertThat(first.comments()).extracting(c -> c.writer().name())
        .containsExactlyInAnyOrder("Bob", "Cy");
    assertThat(first.commentsCount()).isEqualTo(2);
    assertThat(names(first.tags())).containsExactly("java", "sql");
    Post many = posts.get(40L);
    assertThat(many.user().id()).isEqualTo(2);
    assertThat(many.comments()).isEmpty();
    assertThat(many.tags()).isEmpty();
    assertThat(many.commentsCount()).isZero();
  }

  @Test
  void nestedPathsLoadInnerLevelsFirst() throws Exception {
    Captured<List<User>> run = t.capture(() ->
        Models.query(User.class).with("posts.comments.writer").get());
    assertThat(run.statements()).hasSize(4);
    Map<Long, User> users = byId(run.result(), User::id);
    Post adaOne = users.get(1L).posts().stream()
        .filter(p -> p.id() == 1).findFirst().orElseThrow();
    assertThat(adaOne.comments()).extracting(c -> c.writer().name())
        .containsExactlyInAnyOrder("Bob", "Cy");
    assertThat(adaOne.user()).isNull();
  }

  @Test
  void pathsSharingAPrefixLoadItOnce() throws Exception {
    Captured<List<Post>> comments = t.capture(() ->
        Models.query(Post.class).with("comments", "comments.writer", "comments.post").get());
    assertThat(comments.statements()).hasSize(4);

    Captured<List<Post>> users = t.capture(() ->
        Models.query(Post.class).with("user", "user.profile", "user").get());
    assertThat(users.statements()).hasSize(3);
    assertThat(byId(users.result(), Post::id).get(3L).user().profile().bio())
        .isEqualTo("Bob's");
  }

  @Test
  void anUnknownRelationshipIsRefusedBeforeAnyQuery() throws Exception {
    t.run(() -> {
      Captured<Object> run = ModelQueryLog.capture(() -> {
        assertThatThrownBy(() -> Models.query(Post.class).with("user", "comments.author"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("Comment has no relationship 'author' (in 'comments.author')");
        assertThatThrownBy(() -> Models.query(Post.class).with("title"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("Post has no relationship 'title' (in 'title')");
        assertThatThrownBy(() -> Models.loadMany(List.of(Models.find(Post.class, 1)), "nope"))
            .isInstanceOf(IllegalArgumentException.class);
        return null;
      });
      assertThat(run.statements()).hasSize(1);
    });
  }

  @Test
  void singleRowTerminalsLoadToo() throws Exception {
    t.run(() -> {
      Post post = Models.query(Post.class).with("user", "tags").withCount("comments").find(1);
      assertThat(post.user().name()).isEqualTo("Ada");
      assertThat(post.tags()).hasSize(2);
      assertThat(post.commentsCount()).isEqualTo(2);
      Post first = Models.query(Post.class).with("comments").orderBy(Post_.ID).first();
      assertThat(first.comments()).hasSize(2);
      Post sole = Models.query(Post.class).whereEq(Post_.ID, 2).with("comments").sole();
      assertThat(sole.comments()).isEmpty();
    });
  }

  // ---- constraints -----------------------------------------------------------------------

  @Test
  void withQueryFiltersAndOrdersEachParentsList() throws Exception {
    t.run(() -> {
      DB.table("posts").insert(Blog.post(5, 1, "Ada three", Blog.AT.plusSeconds(60)));
      Map<Long, User> users = byId(Models.query(User.class)
          .withQuery("posts", q -> q.whereNotNull(Post_.PUBLISHED_AT).latest(Post_.PUBLISHED_AT))
          .get(), User::id);
      assertThat(users.get(1L).posts()).extracting(Post::title)
          .containsExactly("Ada three", "Ada one");
      assertThat(users.get(2L).posts()).extracting(Post::title).containsExactly("Bob one");
      assertThat(users.get(3L).posts()).isEmpty();
    });
  }

  @Test
  void withQueryConstrainsTheLastLevelOfAPathAndMayLoadMore() throws Exception {
    Captured<List<User>> run = t.capture(() -> Models.query(User.class)
        .withQuery("posts.comments", q -> q.whereNe(Comment_.AUTHOR_ID, 3).with("writer"))
        .get());
    assertThat(run.statements()).hasSize(4);
    Post adaOne = byId(run.result(), User::id).get(1L).posts().stream()
        .filter(p -> p.id() == 1).findFirst().orElseThrow();
    assertThat(adaOne.comments()).extracting(c -> c.writer().name()).containsExactly("Bob");
  }

  @Test
  void withQueryRefusesALimitAndUnknownColumns() throws Exception {
    t.run(() -> {
      assertThatThrownBy(() -> Models.query(User.class).withQuery("posts", q -> q.limit(3)))
          .isInstanceOf(UnsupportedOperationException.class)
          .hasMessageContaining("withQuery('posts')");
      assertThatThrownBy(() -> Models.query(User.class).withQuery("posts", q -> q.forPage(1, 2)))
          .isInstanceOf(UnsupportedOperationException.class);
      assertThatThrownBy(() -> Models.query(User.class).withQuery("posts", q -> q.whereEq("x", 1)))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessage("Post has no column 'x'");
    });
  }

  // ---- counts ----------------------------------------------------------------------------

  @Test
  void withCountRunsOneGroupedQueryAndFillsZeros() throws Exception {
    Captured<List<User>> run = t.capture(() -> Models.query(User.class).withCount("posts").get());
    assertThat(run.statements()).hasSize(2);
    assertThat(run.statements().get(1)).contains("count(*)").contains("group by");
    Map<Long, User> users = byId(run.result(), User::id);
    assertThat(users.get(1L).postsCount()).isEqualTo(2);
    assertThat(users.get(3L).postsCount()).isZero();
    assertThat(users.get(1L).posts()).isNull();
  }

  @Test
  void withCountNeedsACountComponent() throws Exception {
    t.run(() -> {
      assertThatThrownBy(() -> Models.query(Post.class).withCount("tags"))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessage("Post has no @Count(\"tags\") component");
      assertThatThrownBy(() -> Models.query(Post.class).withCount("nope"))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessage("Post has no relationship 'nope'");
    });
  }

  // ---- load and loadMissing --------------------------------------------------------------

  @Test
  void loadFillsAndReplacesRelationships() throws Exception {
    t.run(() -> {
      Post post = Models.find(Post.class, 1);
      Post loaded = Models.load(post, "user", "tags");
      assertThat(loaded.user().name()).isEqualTo("Ada");
      assertThat(loaded.tags()).hasSize(2);
      assertThat(post.user()).isNull();

      DB.table("post_tag").whereEq("tag_id", 2).delete();
      Captured<Post> again = ModelQueryLog.capture(() -> Models.load(loaded, "tags"));
      assertThat(again.statements()).hasSize(1);
      assertThat(again.result().tags()).hasSize(1);
    });
  }

  @Test
  void loadManyRunsOneQueryForTheListAndNoneForAnEmptyList() throws Exception {
    t.run(() -> {
      List<Post> posts = Models.query(Post.class).orderBy(Post_.ID).get();
      Captured<List<Post>> run = ModelQueryLog.capture(
          () -> Models.loadMany(posts, "user", "comments"));
      assertThat(run.statements()).hasSize(2);
      assertThat(run.result()).extracting(p -> p.user().name())
          .containsExactly("Ada", "Ada", "Bob", "Bob");
      Captured<List<Post>> none = ModelQueryLog.capture(
          () -> Models.loadMany(List.<Post>of(), "user"));
      assertThat(none.result()).isEmpty();
      assertThat(none.statements()).isEmpty();
    });
  }

  @Test
  void loadMissingLoadsOnlyNullRelationships() throws Exception {
    t.run(() -> {
      List<Post> posts = Models.query(Post.class).orderBy(Post_.ID).get();
      Post withUser = Models.load(posts.get(0), "user");
      User bob = Models.find(User.class, 2);
      Post stale = Post_.META.with(withUser, "user", bob);

      Captured<Post> nothing = ModelQueryLog.capture(() -> Models.loadMissing(withUser, "user"));
      assertThat(nothing.statements()).isEmpty();
      assertThat(nothing.result()).isEqualTo(withUser);

      Captured<List<Post>> some = ModelQueryLog.capture(() -> Models.loadManyMissing(
          List.of(withUser, posts.get(2)), "user", "comments"));
      assertThat(some.statements()).hasSize(2);
      assertThat(some.result().get(0).user()).isSameAs(withUser.user());
      assertThat(some.result().get(1).user().name()).isEqualTo("Bob");
      assertThat(some.result().get(0).comments()).hasSize(2);

      assertThat(Models.loadMissing(stale, "user").user()).isSameAs(bob);
      assertThat(Models.load(stale, "user").user().name()).isEqualTo("Ada");
    });
  }

  @Test
  void loadMissingLoadsTheRestOfAPathOntoRelationshipsAlreadyLoaded() throws Exception {
    t.run(() -> {
      List<Post> posts = Models.query(Post.class).whereIn(Post_.ID, List.of(1L, 3L))
          .orderBy(Post_.ID).with("comments").get();

      Captured<List<Post>> run =
          ModelQueryLog.capture(() -> Models.loadManyMissing(posts, "comments.writer"));

      assertThat(run.statements()).hasSize(1);
      assertThat(run.statements().getFirst()).endsWith(" where \"users\".\"id\" in (?, ?, ?)");
      List<Post> loaded = run.result();
      assertThat(loaded.get(0).comments()).extracting(c -> c.writer().name())
          .containsExactlyInAnyOrder("Bob", "Cy");
      assertThat(loaded.get(1).comments()).extracting(c -> c.writer().name())
          .containsExactly("Ada");
      assertThat(loaded.get(0).title()).isEqualTo("Ada one");
      assertThat(posts.get(0).comments().getFirst().writer()).isNull();

      Captured<List<Post>> again =
          ModelQueryLog.capture(() -> Models.loadManyMissing(loaded, "comments.writer"));
      assertThat(again.statements()).isEmpty();
      assertThat(again.result()).isEqualTo(loaded);
    });
  }

  @Test
  void loadMissingLoadsLoadedAndMissingLevelsTogetherInOneQueryPerLevel() throws Exception {
    t.run(() -> {
      Post withComments = Models.load(Models.find(Post.class, 1), "comments");
      Post bare = Models.find(Post.class, 3);

      Captured<List<Post>> run = ModelQueryLog.capture(
          () -> Models.loadManyMissing(List.of(withComments, bare), "comments.writer"));

      assertThat(run.statements()).hasSize(2);
      assertThat(run.statements().get(0)).endsWith(" where \"comments\".\"post_id\" in (?)");
      assertThat(run.statements().get(1)).endsWith(" where \"users\".\"id\" in (?, ?, ?)");
      assertThat(run.result().get(0).comments()).extracting(c -> c.writer().name())
          .containsExactlyInAnyOrder("Bob", "Cy");
      assertThat(run.result().get(1).comments()).extracting(c -> c.writer().name())
          .containsExactly("Ada");
    });
  }

  @Test
  void loadMissingFollowsABelongsToAlreadyLoaded() throws Exception {
    t.run(() -> {
      Comment comment = Models.load(Models.find(Comment.class, 3), "post");
      Captured<Comment> run =
          ModelQueryLog.capture(() -> Models.loadMissing(comment, "post.user"));
      assertThat(run.statements()).hasSize(1);
      assertThat(run.result().post().user().name()).isEqualTo("Bob");
      assertThat(run.result().post().title()).isEqualTo("Bob one");
    });
  }

  // ---- chunking --------------------------------------------------------------------------

  @Test
  void keySetsAboveAThousandRunInChunks() throws Exception {
    t.run(() -> {
      List<Values> users = new ArrayList<>();
      List<Values> posts = new ArrayList<>();
      for (long i = 0; i < 1100; i++) {
        users.add(Blog.user(1000 + i, "U" + i));
        posts.add(Blog.post(1000 + i, 1000 + i, "P" + i, null));
      }
      DB.table("users").insert(users.toArray(Values[]::new));
      DB.table("posts").insert(posts.toArray(Values[]::new));
    });
    Captured<List<Post>> run = t.capture(() -> Models.query(Post.class)
        .whereGe(Post_.ID, 1000).with("user").withCount("comments").get());
    assertThat(run.result()).hasSize(1100);
    assertThat(run.statements()).hasSize(5);
    for (Post post : run.result()) {
      assertThat(post.user().id()).isEqualTo(post.userId());
      assertThat(post.commentsCount()).isZero();
    }
  }

  // ---- JSON ------------------------------------------------------------------------------

  @Test
  void jsonWritesNullColumnsButLeavesOutUnloadedRelationshipsAndNullCounts() throws Exception {
    t.run(() -> {
      Post post = Models.query(Post.class).with("user", "comments").find(2);
      String json = Json.string(post);
      assertThat(json).contains("\"title\":\"Ada two\"")
          .contains("\"user_id\":1")
          .contains("\"body\":null")
          .contains("\"user\":{")
          .contains("\"name\":\"Ada\"")
          .contains("\"comments\":[]")
          .doesNotContain("\"tags\"")
          .doesNotContain("comments_count")
          .doesNotContain("\"profile\"");

      Post counted = Models.query(Post.class).withCount("comments").find(1);
      assertThat(Json.string(counted)).contains("\"comments_count\":2")
          .doesNotContain("\"comments\"");
    });
  }

  @Test
  void relationshipsAreNeverLoadedLazily() throws Exception {
    t.run(() -> {
      Post post = Models.find(Post.class, 1);
      Captured<Object> run = ModelQueryLog.capture(() -> {
        assertThat(post.user()).isNull();
        assertThat(post.comments()).isNull();
        assertThat(post.tags()).isNull();
        assertThat(post.commentsCount()).isNull();
        return null;
      });
      assertThat(run.statements()).isEmpty();
      assertThat(Models.query(Comment.class).with("post").get())
          .extracting(c -> c.post().id()).hasSize(3);
      assertThat(Models.query(Comment.class).with("post").get().stream()
          .map(Comment::post).max(Comparator.comparingLong(Post::id)).orElseThrow().id())
          .isEqualTo(3);
    });
  }
}
