package app;

import static org.assertj.core.api.Assertions.assertThat;

import app.models.Comment;
import app.models.Post;
import io.belac.larajava.database.DB;
import io.belac.larajava.database.model.Models;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/// Adding comments: validation, and the comment and the post's stamp written together.
class CommentsTest {

  private TestApp t;
  private Post post;

  @BeforeEach
  void boot() {
    t = new TestApp();
    post = t.post("Hello", Instant.parse("2026-12-01T00:00:00Z"));
  }

  @AfterEach
  void close() {
    t.close();
  }

  private String url() {
    return "/api/posts/" + post.id() + "/comments";
  }

  private long comments() {
    return t.call(() -> Models.query(Comment.class).count());
  }

  @Test
  void storeCreatesTheCommentAndStampsThePost() {
    t.api.postJson(url(), Map.of("body", "Nice", "user_id", 2))
        .assertCreated()
        .assertJsonPath("body", "Nice")
        .assertJsonPath("post_id", post.id())
        .assertJsonPath("user_id", 2)
        .assertJsonMissingPath("user");

    assertThat(comments()).isEqualTo(1);
    Post stamped = t.call(() -> Models.find(Post.class, post.id()));
    assertThat(stamped.lastCommentedAt()).isEqualTo(t.clock.instant());
    t.http.getJson("/api/posts")
        .assertJsonPath("data.0.comments_count", 1)
        .assertJsonPath("data.0.last_commented_at", "2026-12-11T09:30:00Z");
  }

  @Test
  void storeValidatesTheBodyAndTheUser() {
    t.api.postJson(url(), Map.of())
        .assertUnprocessable()
        .assertInvalid("body", "The body field is required.")
        .assertInvalid("user_id", "The user id field is required.");
    t.api.postJson(url(), Map.of("body", "x", "user_id", 99))
        .assertUnprocessable()
        .assertInvalid("user_id", "The selected user id is invalid.");
    assertThat(comments()).isZero();
  }

  @Test
  void storeToAMissingPostIsNotFound() {
    t.api.postJson("/api/posts/99/comments", Map.of("body", "x", "user_id", 1))
        .assertNotFound();
  }

  @Test
  void aFailingSecondWriteRollsTheCommentBack() {
    t.call(() -> {
      DB.unprepared("""
          create trigger posts_locked before update on posts
          begin select raise(abort, 'posts are locked'); end""");
      return null;
    });

    t.api.postJson(url(), Map.of("body", "Nice", "user_id", 2)).assertStatus(500);

    assertThat(comments()).isZero();
  }
}
