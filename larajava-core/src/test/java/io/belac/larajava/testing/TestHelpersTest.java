package io.belac.larajava.testing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.belac.larajava.config.Env;
import io.belac.larajava.foundation.Application;
import io.belac.larajava.http.HttpException;
import io.belac.larajava.http.Method;
import io.belac.larajava.http.Request;
import io.belac.larajava.http.Response;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/// The Laravel-named request helpers of [TestClient] and assertions of [TestResponse].
class TestHelpersTest {

  private Application app;
  private TestClient http;

  @BeforeEach
  void boot() {
    app = Application.configure(Env.of(Map.of()))
        .withRouting(r -> {
          r.any("/echo", TestHelpersTest::echo);
          r.get("/doc", req -> Response.json(doc()));
          r.post("/created", req -> Response.json(201, Map.of("id", 1)));
          r.delete("/gone", req -> Response.noContent());
          r.get("/401", req -> {
            throw new HttpException(401, "Unauthenticated.");
          });
          r.get("/403", req -> {
            throw new HttpException(403, "No.");
          });
          r.get("/422", req -> {
            throw new HttpException(422, "Bad.");
          });
        })
        .build();
    http = TestClient.of(app);
  }

  @AfterEach
  void close() {
    app.close();
  }

  /// Answers with the method, the body, its content type and the `Accept` header.
  private static Response echo(Request req) {
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("method", req.method().name());
    out.put("body", new String(req.body()));
    out.put("type", String.valueOf(req.header("Content-Type")));
    out.put("accept", String.valueOf(req.header("Accept")));
    return Response.json(out);
  }

  private static Map<String, Object> doc() {
    Map<String, Object> user = new LinkedHashMap<>();
    user.put("name", "Ada");
    user.put("deleted_at", null);
    Map<String, Object> doc = new LinkedHashMap<>();
    doc.put("user", user);
    doc.put("tags", List.of("a", "b", "c"));
    doc.put("empty", List.of());
    doc.put("published_at", null);
    return doc;
  }

  @Test
  void jsonRequestsSendTheBodyAsJsonAndAskForJson() {
    for (TestResponse r : Arrays.asList(
        http.postJson("/echo", Map.of("a", 1)),
        http.putJson("/echo", Map.of("a", 1)),
        http.patchJson("/echo", Map.of("a", 1)),
        http.deleteJson("/echo", Map.of("a", 1)))) {
      r.assertOk()
          .assertJsonPath("body", "{\"a\":1}")
          .assertJsonPath("type", "application/json")
          .assertJsonPath("accept", "application/json");
    }
    http.postJson("/echo", Map.of()).assertJsonPath("method", "POST");
    http.putJson("/echo", Map.of()).assertJsonPath("method", "PUT");
    http.patchJson("/echo", Map.of()).assertJsonPath("method", "PATCH");
    http.deleteJson("/echo", Map.of()).assertJsonPath("method", "DELETE");
  }

  @Test
  void getJsonAndDeleteJsonSendNoBodyAndAskForJson() {
    http.getJson("/echo").assertOk()
        .assertJsonPath("method", "GET")
        .assertJsonPath("body", "")
        .assertJsonPath("type", "null")
        .assertJsonPath("accept", "application/json");
    http.deleteJson("/echo").assertOk()
        .assertJsonPath("method", "DELETE")
        .assertJsonPath("accept", "application/json");
  }

  @Test
  void putAndPatchSendPlainText() {
    http.put("/echo", "hi").assertJsonPath("method", "PUT").assertJsonPath("body", "hi")
        .assertJsonPath("type", "text/plain");
    http.patch("/echo", "yo").assertJsonPath("method", "PATCH").assertJsonPath("body", "yo");
    http.post("/echo", "p").assertJsonPath("method", "POST").assertJsonPath("body", "p");
  }

  @Test
  void statusAssertionsHaveLaravelsNames() {
    http.postJson("/created", Map.of()).assertCreated();
    http.deleteJson("/gone").assertNoContent();
    http.getJson("/401").assertUnauthorized();
    http.getJson("/403").assertForbidden();
    http.getJson("/422").assertUnprocessable();

    assertThatThrownBy(() -> http.getJson("/doc").assertCreated())
        .isInstanceOf(AssertionError.class)
        .hasMessageContaining("expected status 201 but got 200");
  }

  @Test
  void assertJsonPathWithNullNeedsAJsonNullThere() {
    http.getJson("/doc").assertJsonPath("published_at", null)
        .assertJsonPath("user.deleted_at", null);

    assertThatThrownBy(() -> http.getJson("/doc").assertJsonPath("nothing", null))
        .isInstanceOf(AssertionError.class)
        .hasMessageContaining("no JSON value at 'nothing' (the path is absent");
    assertThatThrownBy(() -> http.getJson("/doc").assertJsonPath("user.name", null))
        .isInstanceOf(AssertionError.class)
        .hasMessageContaining("expected null at 'user.name' but got \"Ada\"");
  }

  @Test
  void assertJsonMissingPathPassesOnlyWhenNothingIsThere() {
    http.getJson("/doc").assertJsonMissingPath("comments")
        .assertJsonMissingPath("user.email")
        .assertJsonMissingPath("tags.5")
        .assertJsonMissingPath("nothing.deeper");

    assertThatThrownBy(() -> http.getJson("/doc").assertJsonMissingPath("published_at"))
        .isInstanceOf(AssertionError.class)
        .hasMessageContaining("expected no JSON value at 'published_at' but got null");
    assertThatThrownBy(() -> http.getJson("/doc").assertJsonMissingPath("user"))
        .isInstanceOf(AssertionError.class);
  }

  @Test
  void assertJsonCountCountsTheItemsOfAnArray() {
    http.getJson("/doc").assertJsonCount("tags", 3).assertJsonCount("empty", 0);

    assertThatThrownBy(() -> http.getJson("/doc").assertJsonCount("tags", 2))
        .isInstanceOf(AssertionError.class)
        .hasMessageContaining("expected 2 items at 'tags' but got 3");
    assertThatThrownBy(() -> http.getJson("/doc").assertJsonCount("missing", 0))
        .isInstanceOf(AssertionError.class)
        .hasMessageContaining("no JSON value at 'missing'");
    assertThatThrownBy(() -> http.getJson("/doc").assertJsonCount("user.name", 1))
        .isInstanceOf(AssertionError.class)
        .hasMessageContaining("expected an array at 'user.name'");
  }

  @Test
  void theOldJsonHelperStillWorks() {
    assertThat(http.json(Method.POST, "/echo", Map.of("a", 1)).status())
        .isEqualTo(200);
  }
}
