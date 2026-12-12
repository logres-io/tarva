package app;

import static org.assertj.core.api.Assertions.assertThat;

import app.models.Post;
import io.belac.larajava.database.model.Models;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/// The posts API: reading, writing, validation and publishing.
class PostsTest {

  private static final Instant START = Instant.parse("2026-12-01T00:00:00Z");

  private TestApp t;

  @BeforeEach
  void boot() {
    t = new TestApp();
  }

  @AfterEach
  void close() {
    t.close();
  }

  private void publishTwentyPostsAndOneDraft() {
    for (int i = 1; i <= 20; i++) {
      t.post("Post " + i, START.plusSeconds(i));
    }
    t.post("Draft", null);
  }

  private Post stored(long id) {
    return t.call(() -> Models.find(Post.class, id));
  }

  // ---- index and show ----------------------------------------------------------------------

  @Test
  void indexPaginatesPublishedPostsNewestFirstInLaravelsShape() {
    publishTwentyPostsAndOneDraft();

    t.http.getJson("/api/posts")
        .assertOk()
        .assertJsonPath("current_page", 1)
        .assertJsonPath("per_page", 15)
        .assertJsonPath("total", 20)
        .assertJsonPath("last_page", 2)
        .assertJsonCount("data", 15)
        .assertJsonPath("data.0.title", "Post 20")
        .assertJsonPath("data.0.user_id", 1)
        .assertJsonPath("data.0.published_at", "2026-12-01T00:00:20Z")
        .assertJsonPath("data.0.last_commented_at", null)
        .assertJsonPath("data.0.user.name", "Ada")
        .assertJsonPath("data.0.comments_count", 0)
        .assertJsonMissingPath("data.0.comments")
        .assertJsonPath("data.14.title", "Post 6")
        .assertJsonPath("next_page_url", "http://localhost/api/posts?page=2")
        .assertJsonPath("prev_page_url", null);
  }

  @Test
  void indexPageTwoHoldsTheRest() {
    publishTwentyPostsAndOneDraft();

    t.http.get("/api/posts?page=2")
        .assertOk()
        .assertJsonCount("data", 5)
        .assertJsonPath("current_page", 2)
        .assertJsonPath("from", 16)
        .assertJsonPath("to", 20)
        .assertJsonPath("data.4.title", "Post 1")
        .assertJsonPath("next_page_url", null)
        .assertJsonPath("prev_page_url", "http://localhost/api/posts?page=1");
  }

  @Test
  void showLoadsTheAuthorAndTheCommentsWithTheirAuthors() {
    Post post = t.post("Hello", START);
    t.api.postJson("/api/posts/" + post.id() + "/comments",
        Map.of("body", "Nice", "user_id", 2)).assertCreated();

    t.http.getJson("/api/posts/" + post.id())
        .assertOk()
        .assertJsonPath("title", "Hello")
        .assertJsonPath("user_id", 1)
        .assertJsonPath("user.name", "Ada")
        .assertJsonMissingPath("comments_count")
        .assertJsonCount("comments", 1)
        .assertJsonPath("comments.0.body", "Nice")
        .assertJsonPath("comments.0.post_id", post.id())
        .assertJsonPath("comments.0.user.name", "Grace");
  }

  @Test
  void showIsNotFoundForAMissingOrNonNumericId() {
    t.http.getJson("/api/posts/99").assertNotFound();
    t.http.getJson("/api/posts/abc").assertNotFound();
  }

  @Test
  void writingNeedsTheToken() {
    Post post = t.post("Hello", null);
    String url = "/api/posts/" + post.id();

    t.http.postJson("/api/posts", Map.of()).assertUnauthorized();
    t.http.putJson(url, Map.of()).assertUnauthorized();
    t.http.deleteJson(url).assertUnauthorized();
    t.http.postJson(url + "/publish", Map.of()).assertUnauthorized();
    t.http.postJson(url + "/comments", Map.of()).assertUnauthorized();
  }

  // ---- store -------------------------------------------------------------------------------

  @Test
  void storeCreatesThePostAndAnswers201() {
    t.api.postJson("/api/posts", Map.of("title", "Hello", "body", "First post", "user_id", 1))
        .assertCreated()
        .assertJsonPath("id", 1)
        .assertJsonPath("user_id", 1)
        .assertJsonPath("title", "Hello")
        .assertJsonPath("published_at", null)
        .assertJsonPath("created_at", "2026-12-11T09:30:00Z")
        .assertJsonMissingPath("user")
        .assertJsonMissingPath("comments_count");

    assertThat(stored(1).userId()).isEqualTo(1);
    assertThat(stored(1).createdAt()).isEqualTo(t.clock.instant());
  }

  @Test
  void storeRequiresTitleBodyAndUser() {
    t.api.postJson("/api/posts", Map.of())
        .assertUnprocessable()
        .assertInvalid("title", "The title field is required.")
        .assertInvalid("body", "The body field is required.")
        .assertInvalid("user_id", "The user id field is required.");
  }

  @Test
  void storeRejectsATitleThatIsTooLong() {
    t.api.postJson("/api/posts", Map.of("title", "x".repeat(256), "body", "b", "user_id", 1))
        .assertUnprocessable()
        .assertInvalid("title", "The title field must not be greater than 255 characters.");
  }

  @Test
  void storeRejectsATitleAlreadyTaken() {
    t.post("Taken", null);

    t.api.postJson("/api/posts", Map.of("title", "Taken", "body", "b", "user_id", 1))
        .assertUnprocessable()
        .assertInvalid("title", "The title has already been taken.");
  }

  @Test
  void storeRejectsAnUnknownUser() {
    t.api.postJson("/api/posts", Map.of("title", "Hi", "body", "b", "user_id", 99))
        .assertUnprocessable()
        .assertValid("title")
        .assertInvalid("user_id", "The selected user id is invalid.");
  }

  // ---- update and delete -------------------------------------------------------------------

  @Test
  void updateWritesOnlyTheFieldsSent() {
    Post post = t.post("Before", START);
    t.clock.set(Instant.parse("2026-12-12T10:00:00Z"));

    t.api.putJson("/api/posts/" + post.id(), Map.of("body", "After"))
        .assertOk()
        .assertJsonPath("title", "Before")
        .assertJsonPath("body", "After")
        .assertJsonPath("published_at", "2026-12-01T00:00:00Z")
        .assertJsonPath("updated_at", "2026-12-12T10:00:00Z");

    Post updated = stored(post.id());
    assertThat(updated.title()).isEqualTo("Before");
    assertThat(updated.body()).isEqualTo("After");
    assertThat(updated.publishedAt()).isEqualTo(START);
    assertThat(updated.updatedAt()).isEqualTo(t.clock.instant());
  }

  @Test
  void updateMayKeepThePostsOwnTitleButNotTakeAnothers() {
    Post post = t.post("Mine", null);
    t.post("Theirs", null);
    String url = "/api/posts/" + post.id();

    t.api.putJson(url, Map.of("title", "Mine", "body", "Edited")).assertOk();
    t.api.putJson(url, Map.of("title", "Theirs"))
        .assertUnprocessable()
        .assertInvalid("title", "The title has already been taken.");
  }

  @Test
  void updateValidatesOnlyWhatIsSent() {
    Post post = t.post("Mine", null);

    t.api.putJson("/api/posts/" + post.id(), Map.of()).assertOk().assertJsonPath("title", "Mine");
    t.api.putJson("/api/posts/" + post.id(), Map.of("title", "x".repeat(256)))
        .assertUnprocessable()
        .assertInvalid("title");
  }

  @Test
  void updateOfAMissingPostIsNotFound() {
    t.api.putJson("/api/posts/99", Map.of("body", "x")).assertNotFound();
  }

  @Test
  void deleteRemovesThePostAndAnswers204() {
    Post post = t.post("Gone", null);

    t.api.deleteJson("/api/posts/" + post.id()).assertNoContent();

    t.http.getJson("/api/posts/" + post.id()).assertNotFound();
    t.api.deleteJson("/api/posts/" + post.id()).assertNotFound();
  }

  // ---- publish -----------------------------------------------------------------------------

  @Test
  void publishStampsThePostWithTheAppClock() {
    Post post = t.post("Soon", null);
    t.clock.set(Instant.parse("2026-12-24T08:00:00Z"));

    t.http.getJson("/api/posts/" + post.id()).assertJsonPath("published_at", null);

    t.api.postJson("/api/posts/" + post.id() + "/publish", Map.of())
        .assertOk()
        .assertJsonPath("published_at", "2026-12-24T08:00:00Z")
        .assertJsonPath("updated_at", "2026-12-24T08:00:00Z");

    assertThat(stored(post.id()).publishedAt()).isEqualTo(Instant.parse("2026-12-24T08:00:00Z"));
    t.http.getJson("/api/posts").assertJsonPath("data.0.title", "Soon");
  }
}
