package io.belac.larajava.database.pagination;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.belac.larajava.concurrent.Threads;
import io.belac.larajava.config.Env;
import io.belac.larajava.database.DB;
import io.belac.larajava.database.Database;
import io.belac.larajava.database.Values;
import io.belac.larajava.database.model.Models;
import io.belac.larajava.database.model.Post;
import io.belac.larajava.database.model.PostStatus;
import io.belac.larajava.database.model.Post_;
import io.belac.larajava.database.model.User;
import io.belac.larajava.database.model.User_;
import io.belac.larajava.database.schema.Schema;
import io.belac.larajava.foundation.Application;
import io.belac.larajava.json.Json;
import io.belac.larajava.testing.MutableClock;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class CursorPaginationAndBulkWritesTest {

  private static final Instant START = Instant.parse("2026-12-13T11:00:00Z");

  private static Application openApp(Path dir, MutableClock clock) throws Exception {
    String url = "sqlite:" + dir.resolve("cursor.db").toAbsolutePath();
    Application app = Application.configure(Env.of(Map.of(
            "DATABASE_URL", url,
            "APP_URL", "https://example.test")))
        .withThreads(Threads.create(1))
        .withClock(clock)
        .withServices(Database.KEY, Database::boot)
        .build();
    app.call(() -> {
      Schema.create("users", t -> {
        t.id();
        t.string("name");
        t.string("email").unique();
        t.bool("admin").defaultValue(false);
        t.decimal("credit", 10, 2).defaultValue(5);
        t.timestamp("created_at");
        t.timestamp("updated_at");
      });
      Schema.create("posts", t -> {
        t.id();
        t.bigInteger("user_id");
        t.string("title");
        t.text("body").nullable();
        t.string("status");
        t.bigInteger("votes").defaultValue(0);
        t.doubleColumn("rating").nullable();
        t.timestamp("published_at").nullable();
        t.timestamp("created_at");
        t.timestamp("updated_at");
      });
      return null;
    });
    return app;
  }

  @Test
  void cursorPaginatesForwardAndBackwardWithTiesAndLaravelJson(@TempDir Path dir) throws Exception {
    MutableClock clock = new MutableClock(START);
    try (Application app = openApp(dir, clock)) {
      app.call(() -> {
        User u = Models.create(User.class, Values.of(User_.NAME, "Ada", User_.EMAIL, "ada@example.test"));
        // 5 posts with tied votes (10, 10, 5, 5, 1)
        long[] votes = {10, 10, 5, 5, 1};
        for (int i = 0; i < votes.length; i++) {
          Models.create(Post.class, Values.of(
              Post_.USER_ID, u.id(),
              Post_.TITLE, "Post " + (i + 1),
              Post_.STATUS, PostStatus.PUBLISHED,
              Post_.VOTES, votes[i]));
        }

        // Page 1: votes DESC, id ASC -> [Post 1 (10), Post 2 (10)]
        CursorPaginator<Post> p1 = Models.query(Post.class)
            .orderByDesc(Post_.VOTES)
            .orderBy(Post_.ID)
            .with("user")
            .cursorPaginate(CursorPage.of((String) null, 2))
            .withPath("/api/posts");
        assertThat(p1.items()).extracting(Post::title).containsExactly("Post 1", "Post 2");
        assertThat(p1.items().getFirst().user()).isNotNull();
        assertThat(p1.onFirstPage()).isTrue();
        assertThat(p1.hasMorePages()).isTrue();
        assertThat(p1.previousCursor()).isNull();
        assertThat(p1.nextPageUrl()).startsWith("https://example.test/api/posts?cursor=");

        // JSON shape & key order matches Laravel
        String json = Json.string(p1);
        assertThat(json)
            .contains("\"data\":")
            .contains("\"path\":\"https://example.test/api/posts\"")
            .contains("\"per_page\":2")
            .contains("\"next_cursor\":\"")
            .contains("\"prev_cursor\":null");

        // Page 2 -> [Post 3 (5), Post 4 (5)]
        CursorPaginator<Post> p2 = Models.query(Post.class)
            .orderByDesc(Post_.VOTES)
            .orderBy(Post_.ID)
            .cursorPaginate(CursorPage.of(p1.nextCursorEncoded(), 2));
        assertThat(p2.items()).extracting(Post::title).containsExactly("Post 3", "Post 4");
        assertThat(p2.onFirstPage()).isFalse();
        assertThat(p2.hasMorePages()).isTrue();

        // Page 3 -> [Post 5 (1)]
        CursorPaginator<Post> p3 = Models.query(Post.class)
            .orderByDesc(Post_.VOTES)
            .orderBy(Post_.ID)
            .cursorPaginate(CursorPage.of(p2.nextCursorEncoded(), 2));
        assertThat(p3.items()).extracting(Post::title).containsExactly("Post 5");
        assertThat(p3.hasMorePages()).isFalse();
        assertThat(p3.nextCursor()).isNull();
        assertThat(p3.previousCursor()).isNotNull();

        // Walk backward: Page 3 -> Page 2
        CursorPaginator<Post> back2 = Models.query(Post.class)
            .orderByDesc(Post_.VOTES)
            .orderBy(Post_.ID)
            .cursorPaginate(CursorPage.of(p3.previousCursorEncoded(), 2));
        assertThat(back2.items()).extracting(Post::title).containsExactly("Post 3", "Post 4");
        assertThat(back2.hasMorePages()).isTrue();
        assertThat(back2.onFirstPage()).isFalse();

        // Walk backward: Page 2 -> Page 1
        CursorPaginator<Post> back1 = Models.query(Post.class)
            .orderByDesc(Post_.VOTES)
            .orderBy(Post_.ID)
            .cursorPaginate(CursorPage.of(back2.previousCursorEncoded(), 2));
        assertThat(back1.items()).extracting(Post::title).containsExactly("Post 1", "Post 2");
        assertThat(back1.onFirstPage()).isTrue();
        assertThat(back1.hasMorePages()).isTrue();

        // Malformed cursor gracefully falls back to first page
        assertThat(Cursor.decode("not-valid-base64!!!")).isNull();
        CursorPaginator<Post> fallback = Models.query(Post.class)
            .cursorPaginate(CursorPage.of("!!!", 2));
        assertThat(fallback.items()).hasSize(2);

        // Query without orderBy fails cleanly on raw Query
        assertThatThrownBy(() -> DB.table("posts").cursorPaginate(PostRow.class, CursorPage.of((String) null, 2)))
            .isInstanceOf(IllegalStateException.class);
        return null;
      });
    }
  }

  @Test
  void bulkModelWritesAndReplicate(@TempDir Path dir) throws Exception {
    MutableClock clock = new MutableClock(START);
    try (Application app = openApp(dir, clock)) {
      app.call(() -> {
        // insertMany
        int inserted = Models.insertMany(User.class, List.of(
            Values.of(User_.NAME, "Alice", User_.EMAIL, "alice@example.test"),
            Values.of(User_.NAME, "Bob", User_.EMAIL, "bob@example.test")));
        assertThat(inserted).isEqualTo(2);
        assertThat(Models.query(User.class).count()).isEqualTo(2);

        // createMany
        List<User> more = Models.createMany(User.class, List.of(
            Values.of(User_.NAME, "Carol", User_.EMAIL, "carol@example.test"),
            Values.of(User_.NAME, "Dave", User_.EMAIL, "dave@example.test")));
        assertThat(more).hasSize(2);
        assertThat(more.getFirst().id()).isGreaterThan(0);

        // upsert: updates Alice, inserts Eve
        clock.advance(Duration.ofSeconds(30));
        Models.upsert(
            User.class,
            List.of(
                Values.of(User_.NAME, "Alice Updated", User_.EMAIL, "alice@example.test"),
                Values.of(User_.NAME, "Eve", User_.EMAIL, "eve@example.test")),
            List.of(User_.EMAIL),
            List.of(User_.NAME));
        assertThat(Models.query(User.class).whereEq(User_.EMAIL, "alice@example.test").first().name())
            .isEqualTo("Alice Updated");
        assertThat(Models.query(User.class).count()).isEqualTo(5);

        // replicate & replicateAttributes
        User alice = Models.query(User.class).whereEq(User_.EMAIL, "alice@example.test").first();
        clock.advance(Duration.ofSeconds(10));
        User clone = Models.replicate(alice, Values.of(User_.EMAIL, "alice2@example.test"));
        assertThat(clone.id()).isNotEqualTo(alice.id());
        assertThat(clone.name()).isEqualTo("Alice Updated");
        assertThat(clone.email()).isEqualTo("alice2@example.test");
        assertThat(clone.createdAt()).isEqualTo(START.plusSeconds(40));
        return null;
      });
    }
  }
}
