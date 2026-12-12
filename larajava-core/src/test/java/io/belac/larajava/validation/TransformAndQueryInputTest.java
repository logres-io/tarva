package io.belac.larajava.validation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.belac.larajava.config.Env;
import io.belac.larajava.foundation.Application;
import io.belac.larajava.http.Request;
import io.belac.larajava.http.Response;
import io.belac.larajava.testing.TestClient;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class TransformAndQueryInputTest {

  @Test
  void transformsRunBeforeValidationRulesAndLists() {
    InputData data = InputData.of(Map.of(
        "email", "  ADA@Example.COM  ",
        "bio", "  hello   world\t! ",
        "tags", List.of("java", "  rust ")));

    NormalizedSignupInput form = Validate.input(data, NormalizedSignupInput.class);

    assertThat(form.email()).isEqualTo("ada@example.com");
    assertThat(form.bio()).isEqualTo("hello world !");
    assertThat(form.tags()).containsExactly("JAVA", "RUST");
  }

  @Test
  void validationRulesFailAfterTransformIfStillInvalid() {
    InputData data = InputData.of(Map.of(
        "email", "  UNKNOWN@Example.COM  ",
        "bio", "ok",
        "tags", List.of("java")));

    assertThatThrownBy(() -> Validate.input(data, NormalizedSignupInput.class))
        .isInstanceOf(ValidationException.class);
  }

  @Test
  void queryInputBindsValidValuesAndLenientlyFallsBackOnStaleOrBogusValues() {
    Application app = Application.configure(Env.of(Map.of()))
        .withRouting(r -> {
          r.get("/issues", (Request req) -> {
            IssueFilterQuery q = req.queryInput(IssueFilterQuery.class);
            return Response.json(q);
          });
          r.get("/team-issues", (Request req) -> {
            RequiredFilterQuery q = req.queryInput(RequiredFilterQuery.class);
            return Response.json(q);
          });
        })
        .build();

    try (app) {
      TestClient client = TestClient.of(app);
      // Valid query params (repeated keys)
      client.get("/issues?status=closed&assignee=42&page=3&archived=true&search=%20Fix%20%20Bug%20&labels=10&labels=20")
          .assertOk()
          .assertJsonPath("status", "CLOSED")
          .assertJsonPath("assignee", 42)
          .assertJsonPath("page", 3)
          .assertJsonPath("archived", true)
          .assertJsonPath("search", "fix bug")
          .assertJsonPath("labels.0", 10)
          .assertJsonPath("labels.1", 20);

      // Bogus/stale bookmarked query params silently fall back to defaults/null (bracket list too)
      client.get("/issues?status=INVALID&assignee=notanumber&page=abc&archived=maybe&labels[]=7&labels[]=oops&labels[]=9")
          .assertOk()
          .assertJsonPath("status", "OPEN")
          .assertJsonPath("page", 1)
          .assertJsonPath("archived", false)
          .assertJsonPath("labels.0", 7)
          .assertJsonPath("labels.1", 9);

      // Missing optional params use defaults
      client.get("/issues")
          .assertOk()
          .assertJsonPath("status", "OPEN")
          .assertJsonPath("page", 1)
          .assertJsonPath("archived", false);

      // Required query param missing -> 400 Bad Request
      client.get("/team-issues").assertStatus(400);

      // Required query param invalid -> 400 Bad Request
      client.get("/team-issues?team_id=abc").assertStatus(400);

      // Required query param valid -> 200 OK
      client.get("/team-issues?team_id=99&page=bogus")
          .assertOk()
          .assertJsonPath("team_id", 99)
          .assertJsonPath("page", 1);
    }
  }
}
