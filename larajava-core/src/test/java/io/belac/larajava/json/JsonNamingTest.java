package io.belac.larajava.json;

import static org.assertj.core.api.Assertions.assertThat;

import io.belac.larajava.config.Env;
import io.belac.larajava.foundation.Application;
import io.belac.larajava.http.Response;
import io.belac.larajava.testing.TestClient;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/// Records are written and read with snake_case names, as Laravel's JSON is; map keys are
/// written as given, and null record values are left out.
class JsonNamingTest {

  private Application app;

  @AfterEach
  void close() {
    if (app != null) {
      app.close();
    }
  }

  @Test
  void aRecordIsWrittenWithSnakeCaseNamesAndWithoutNulls() {
    assertThat(Json.string(new ArticleBody(7, "Hello", null)))
        .isEqualTo("{\"author_id\":7,\"full_title\":\"Hello\"}");
  }

  @Test
  void aRecordIsReadFromSnakeCaseNames() {
    byte[] body = "{\"author_id\":7,\"full_title\":\"Hi\",\"sub_title\":\"There\"}".getBytes();

    assertThat(Json.read(body, ArticleBody.class)).isEqualTo(new ArticleBody(7, "Hi", "There"));
  }

  @Test
  void mapKeysAreWrittenAsGiven() {
    Map<String, Object> map = new LinkedHashMap<>();
    map.put("authorId", 1);
    map.put("sub_title", "x");

    assertThat(Json.string(map)).isEqualTo("{\"authorId\":1,\"sub_title\":\"x\"}");
  }

  @Test
  void aHandlerReadsAndWritesSnakeCaseRecords() {
    app = Application.configure(Env.of(Map.of()))
        .withRouting(r -> r.post("/articles", req -> {
          ArticleBody in = req.json(ArticleBody.class);
          return Response.json(201,
              new ArticleBody(in.authorId() + 1, in.fullTitle().toUpperCase(), in.subTitle()));
        }))
        .build();
    TestClient http = TestClient.of(app);

    http.postJson("/articles", Map.of("author_id", 7, "full_title", "hi", "sub_title", "yo"))
        .assertCreated()
        .assertJsonPath("author_id", 8)
        .assertJsonPath("full_title", "HI")
        .assertJsonPath("sub_title", "yo")
        .assertJsonMissingPath("authorId");
    http.postJson("/articles", Map.of("author_id", 1, "full_title", "a"))
        .assertCreated()
        .assertJsonMissingPath("sub_title");
  }
}
