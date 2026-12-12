package io.belac.larajava.validation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.belac.larajava.config.Env;
import io.belac.larajava.foundation.Application;
import io.belac.larajava.http.HttpException;
import io.belac.larajava.http.Method;
import io.belac.larajava.http.Response;
import io.belac.larajava.testing.TestClient;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/// Validation from a handler to the response: authorization first, then the 422 in Laravel's
/// shape.
class ValidationFlowTest {

  private final Application app = Application.configure(Env.of(Map.of()))
      .withRouting(r -> {
        r.post("/posts", req -> {
          StorePost post = req.validate(StorePost.class);
          return Response.json(Map.of("title", post.title()));
        });
        r.post("/locked", req -> {
          req.validate(LockedPost.class);
          return Response.text("stored");
        });
        r.post("/owned", req -> Response.text(Validate.input(OwnerOnlyPost.class).title()));
        r.post("/banned", req -> {
          throw ValidationException.withMessages("email", "That address is banned.");
        });
      })
      .build();
  private final TestClient http = TestClient.of(app);

  @AfterEach
  void close() {
    app.close();
  }

  private static Map<String, Object> body(Object... pairs) {
    Map<String, Object> map = new LinkedHashMap<>();
    for (int i = 0; i < pairs.length; i += 2) {
      map.put((String) pairs[i], pairs[i + 1]);
    }
    return map;
  }

  @Test
  void aValidRequestReachesTheHandler() {
    http.json(Method.POST, "/posts", body("title", "Hello", "body", "Text", "votes", 2))
        .assertOk()
        .assertJsonPath("title", "Hello");
  }

  @Test
  void oneErrorRendersLaravelsJsonExactly() {
    String json = http.json(Method.POST, "/posts", body("title", "Hello", "votes", 2))
        .assertStatus(422)
        .assertValid("title")
        .assertInvalid("body")
        .assertInvalid("body", "The body field is required.")
        .text();
    assertThat(json).isEqualTo(
        "{\"message\":\"The body field is required.\","
            + "\"errors\":{\"body\":[\"The body field is required.\"]}}");
    http.json(Method.POST, "/posts", body("title", "Hello", "body", "Text")).assertOk();
  }

  @Test
  void severalErrorsCountTheRest() {
    String json = http.json(Method.POST, "/posts", body("title", "x".repeat(256), "votes", -1))
        .assertStatus(422)
        .text();
    assertThat(json).isEqualTo(
        "{\"message\":\"The title field must not be greater than 255 characters. "
            + "(and 2 more errors)\",\"errors\":{"
            + "\"title\":[\"The title field must not be greater than 255 characters.\"],"
            + "\"body\":[\"The body field is required.\"],"
            + "\"votes\":[\"The votes field must be at least 0.\"]}}");
    String two = http.json(Method.POST, "/posts", body("votes", 1, "body", "b", "title", ""))
        .text();
    assertThat(two).isEqualTo(
        "{\"message\":\"The title field is required.\",\"errors\":{"
            + "\"title\":[\"The title field is required.\"]}}");
  }

  @Test
  void oneMoreErrorIsSingular() {
    String json = http.json(Method.POST, "/posts", body("votes", 1)).text();
    assertThat(json).isEqualTo(
        "{\"message\":\"The title field is required. (and 1 more error)\",\"errors\":{"
            + "\"title\":[\"The title field is required.\"],"
            + "\"body\":[\"The body field is required.\"]}}");
  }

  @Test
  void browsersGetAnHtmlPage() {
    String html = http.send(Method.POST, "/posts", "body=%3Cb%3E&votes=1".getBytes(
            StandardCharsets.UTF_8), "application/x-www-form-urlencoded")
        .assertStatus(422)
        .text();
    assertThat(html).isEqualTo("<!doctype html><html><head><meta charset=\"utf-8\">"
        + "<title>422 Unprocessable Content</title></head><body><h1>422</h1>"
        + "<p>The title field is required.</p>"
        + "<ul><li>The title field is required.</li></ul></body></html>");
  }

  @Test
  void aDeniedRequestGets403EvenWithInvalidData() {
    http.json(Method.POST, "/locked", body())
        .assertStatus(403)
        .assertJsonPath("message", "This action is unauthorized.");
    http.json(Method.POST, "/owned", body("owner_id", 2))
        .assertStatus(403)
        .assertJsonPath("message", "Only the owner may post.");
    http.json(Method.POST, "/owned", body("owner_id", 1))
        .assertStatus(422)
        .assertInvalid("title", "The title field is required.");
  }

  @Test
  void handlersRaiseTheirOwnFieldErrors() {
    String json = http.json(Method.POST, "/banned", body()).assertStatus(422).text();
    assertThat(json).isEqualTo("{\"message\":\"That address is banned.\","
        + "\"errors\":{\"email\":[\"That address is banned.\"]}}");
    ValidationException e = ValidationException.withMessages(
        Map.of("email", "Taken.", "name", "Rude."));
    assertThat(e.status()).isEqualTo(422);
    assertThat(e.errors().count()).isEqualTo(2);
    assertThat(e).hasMessageEndingWith(" (and 1 more error)");
    assertThatThrownBy(() -> new ValidationException(new ValidationErrors()))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void malformedJsonIs400() {
    http.withHeader("Accept", "application/json")
        .send(Method.POST, "/posts", "{".getBytes(StandardCharsets.UTF_8), "application/json")
        .assertStatus(400)
        .assertJsonPath("message", "The JSON body is malformed.");
  }

  @Test
  void validationErrorsReadInOrder() {
    ValidationErrors errors = new ValidationErrors();
    assertThat(errors.isEmpty()).isTrue();
    assertThat(errors.first()).isNull();
    assertThat(errors.asMap()).isEmpty();
    errors.add("a", "A1");
    errors.add("b", "B1");
    errors.add("a", "A2");
    assertThat(errors.count()).isEqualTo(3);
    assertThat(errors.first()).isEqualTo("A1");
    assertThat(errors.first("b")).isEqualTo("B1");
    assertThat(errors.get("a")).containsExactly("A1", "A2");
    assertThat(errors.get("c")).isEmpty();
    assertThat(errors.has("b")).isTrue();
    assertThat(errors.asMap()).containsExactly(
        Map.entry("a", List.of("A1", "A2")), Map.entry("b", List.of("B1")));
  }

  @Test
  void authorizationAnswers() {
    assertThat(Authorization.allow().allowed()).isTrue();
    assertThat(Authorization.allow(false))
        .isEqualTo(new Authorization(false, "This action is unauthorized."));
    assertThat(Authorization.deny("No.").message()).isEqualTo("No.");
    HttpException forbidden = HttpException.forbidden();
    assertThat(forbidden.getMessage()).isEqualTo(Authorization.UNAUTHORIZED);
  }
}
