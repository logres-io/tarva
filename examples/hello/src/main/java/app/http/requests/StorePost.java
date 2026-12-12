package app.http.requests;

import static io.belac.larajava.validation.Rule.field;
import static io.belac.larajava.validation.Rule.max;
import static io.belac.larajava.validation.Rule.required;

import app.models.Post;
import app.models.User;
import io.belac.larajava.database.validation.ModelRules;
import io.belac.larajava.validation.Authorization;
import io.belac.larajava.validation.FormRequest;
import io.belac.larajava.validation.Input;
import io.belac.larajava.validation.Rules;

/// The body of `POST /api/posts`.
@Input
public record StorePost(String title, String body, long userId) implements FormRequest {

  @Override
  public Authorization authorize() {
    return Authorization.allow();
  }

  @Override
  public Rules rules() {
    return Rules.of(
        field(StorePost_.TITLE, required(), max(255), ModelRules.unique(Post.class)),
        field(StorePost_.BODY, required()),
        field(StorePost_.USER_ID, required(), ModelRules.exists(User.class)));
  }
}
