package io.belac.larajava.database.model;

import static org.assertj.core.api.Assertions.assertThat;

import io.belac.larajava.database.pagination.Page;
import io.belac.larajava.database.pagination.Paginator;
import io.belac.larajava.database.pagination.SimplePaginator;
import io.belac.larajava.http.Response;
import io.belac.larajava.routing.Router;
import io.belac.larajava.testing.TestClient;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ModelPaginationTest {

  private ModelTestDb t;

  @BeforeEach
  void open() throws Exception {
    t = ModelTestDb.open(ModelPaginationTest::routes);
    t.run(Blog::seed);
  }

  @AfterEach
  void close() {
    t.close();
  }

  private static void routes(Router router) {
    router.get("/posts", request -> Response.json(
        Models.query(Post.class).orderBy(Post_.ID).paginate(Page.fromRequest(2))));
    router.get("/drafts", request -> Response.json(Models.query(Post.class)
        .whereNull(Post_.PUBLISHED_AT).orderBy(Post_.ID).simplePaginate(Page.fromRequest(1))));
  }

  @Test
  void paginateRunsTheCountThePageAndOneQueryPerEagerLoadForThePageOnly() throws Exception {
    Captured<Paginator<Post>> run = t.capture(() -> Models.query(Post.class)
        .orderBy(Post_.ID).with("user").withCount("comments").paginate(Page.of(2, 3)));
    Paginator<Post> page = run.result();

    assertThat(page.items()).extracting(Post::id).containsExactly(4L);
    assertThat(page.items().getFirst().user().name()).isEqualTo("Bob");
    assertThat(page.items().getFirst().commentsCount()).isZero();
    assertThat(page.total()).isEqualTo(4);
    assertThat(page.lastPage()).isEqualTo(2);
    assertThat(run.statements()).hasSize(4);
    assertThat(run.statements().get(0))
        .isEqualTo("select count(*) as \"aggregate\" from \"posts\"");
    assertThat(run.statements().get(1))
        .startsWith("select \"posts\".\"id\", ")
        .endsWith(" from \"posts\" order by \"posts\".\"id\" asc limit ? offset ?");
    // The eager loads bind the page's one key, not the four posts'.
    assertThat(run.statements().get(2)).endsWith(" where \"users\".\"id\" in (?)");
    assertThat(run.statements().get(3)).contains(" in (?) group by ");
  }

  @Test
  void anEmptyResultRunsOnlyTheCount() throws Exception {
    Captured<Paginator<Post>> run = t.capture(() -> Models.query(Post.class)
        .whereEq(Post_.USER_ID, 99).with("user").paginate(Page.of(1, 10)));

    assertThat(run.result().items()).isEmpty();
    assertThat(run.result().total()).isZero();
    assertThat(run.statements()).hasSize(1);
  }

  @Test
  void simplePaginateRunsOneQueryAndThenTheEagerLoads() throws Exception {
    Captured<SimplePaginator<Post>> run = t.capture(() -> Models.query(Post.class)
        .orderBy(Post_.ID).with("user").simplePaginate(Page.of(1, 3)));
    SimplePaginator<Post> page = run.result();

    assertThat(page.items()).extracting(Post::id).containsExactly(1L, 2L, 3L);
    assertThat(page.items()).extracting(p -> p.user().name()).containsExactly("Ada", "Ada", "Bob");
    assertThat(page.hasMorePages()).isTrue();
    assertThat(run.statements()).hasSize(2);
    assertThat(run.statements().get(1)).endsWith(" where \"users\".\"id\" in (?, ?)");

    Captured<SimplePaginator<Post>> last = t.capture(() -> Models.query(Post.class)
        .orderBy(Post_.ID).simplePaginate(Page.of(2, 3)));
    assertThat(last.result().items()).extracting(Post::id).containsExactly(4L);
    assertThat(last.result().hasMorePages()).isFalse();
    assertThat(last.statements()).hasSize(1);
  }

  @Test
  void aRouteReadsThePageFromTheRequest() {
    TestClient http = TestClient.of(t.app);

    http.get("/posts?page=2").assertOk()
        .assertJsonPath("current_page", 2)
        .assertJsonCount("data", 2)
        .assertJsonPath("data.0.id", 3)
        .assertJsonPath("data.0.user_id", 2)
        .assertJsonPath("data.0.body", null)
        .assertJsonPath("data.0.published_at", "2026-12-01T10:00:30Z")
        .assertJsonMissingPath("data.0.user")
        .assertJsonMissingPath("data.0.comments_count")
        .assertJsonPath("data.1.id", 4)
        .assertJsonPath("data.1.published_at", null)
        .assertJsonPath("from", 3)
        .assertJsonPath("to", 4)
        .assertJsonPath("total", 4)
        .assertJsonPath("last_page", 2)
        .assertJsonPath("next_page_url", null)
        .assertJsonPath("prev_page_url", "http://localhost/posts?page=1")
        .assertJsonPath("path", "http://localhost/posts");
    http.get("/posts?page=nope").assertOk().assertJsonPath("current_page", 1)
        .assertJsonPath("next_page_url", "http://localhost/posts?page=2");
    http.get("/drafts?page=2").assertOk()
        .assertJsonPath("data.0.id", 4)
        .assertJsonPath("next_page_url", null)
        .assertJsonPath("current_page_url", "http://localhost/drafts?page=2");
    assertThat(http.get("/drafts").json().get("data").size()).isEqualTo(1);
  }

  @Test
  void itemsAreReadOnly() throws Exception {
    Paginator<Post> page = t.call(() -> Models.query(Post.class).paginate(Page.of(1, 2)));
    assertThat(page.items()).isUnmodifiable();
    List<Long> ids = page.map(Post::id).items();
    assertThat(ids).hasSize(2);
  }
}
