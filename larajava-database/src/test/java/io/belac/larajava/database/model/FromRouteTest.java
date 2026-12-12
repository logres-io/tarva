package io.belac.larajava.database.model;

import static org.assertj.core.api.Assertions.assertThat;

import io.belac.larajava.database.DB;
import io.belac.larajava.database.Values;
import io.belac.larajava.http.Response;
import io.belac.larajava.routing.Router;
import io.belac.larajava.testing.TestClient;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class FromRouteTest {

  private ModelTestDb t;
  private TestClient http;

  @BeforeEach
  void open() throws Exception {
    t = ModelTestDb.open(FromRouteTest::routes);
    t.run(Blog::seed);
    http = TestClient.of(t.app).withHeader("Accept", "application/json");
  }

  @AfterEach
  void close() {
    t.close();
  }

  private static void routes(Router router) {
    router.get("/posts/{post}", request -> Response.json(Models.fromRoute(Post.class, "post")));
    router.get("/tags/{name}",
        request -> Response.json(Models.fromRouteBy(Tag.class, "name", Tag_.NAME)));
    router.get("/tokens/{token}", request -> Response.json(
        Map.of("name", Models.fromRoute(ApiToken.class, "token").name())));
  }

  @Test
  void fromRouteFindsTheModelByKey() {
    http.get("/posts/3").assertOk().assertJsonPath("title", "Bob one").assertJsonPath("id", 3);
  }

  @Test
  void aMissingRowIsNotFound() {
    http.get("/posts/99").assertNotFound();
  }

  @Test
  void aKeyThatDoesNotParseIsNotFound() {
    http.get("/posts/abc").assertNotFound();
    http.get("/tokens/not-a-uuid").assertNotFound();
  }

  @Test
  void aUuidKeyIsParsed() throws Exception {
    UUID id = UUID.fromString("01937a1e-7c00-7000-8000-000000000001");
    t.run(() -> DB.table("personal_access_tokens").insert(
        Values.of("id", id, "user_id", 1, "name", "ci",
            "secret", new byte[] {1}, "uses", 0, "weight", 1.0)));
    http.get("/tokens/" + id).assertOk().assertJsonPath("name", "ci");
    http.get("/tokens/" + UUID.randomUUID()).assertNotFound();
  }

  @Test
  void fromRouteByMatchesAnotherColumn() {
    http.get("/tags/sql").assertOk().assertJsonPath("id", 2);
    assertThat(http.get("/tags/none").status()).isEqualTo(404);
  }
}
