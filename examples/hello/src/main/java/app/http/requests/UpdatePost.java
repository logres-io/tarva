package app.http.requests;

import static io.belac.larajava.validation.Rule.field;
import static io.belac.larajava.validation.Rule.max;
import static io.belac.larajava.validation.Rule.required;

import app.models.Post;
import io.belac.larajava.database.validation.ModelRules;
import io.belac.larajava.foundation.Current;
import io.belac.larajava.validation.Authorization;
import io.belac.larajava.validation.FormRequest;
import io.belac.larajava.validation.Input;
import io.belac.larajava.validation.Rules;
import io.belac.larajava.validation.Sometimes;

/// The body of `PUT /api/posts/{post}`: send only the fields to change.
@Input
public record UpdatePost(Sometimes<String> title, Sometimes<String> body) implements FormRequest {

  @Override
  public Authorization authorize() {
    return Authorization.allow();
  }

  @Override
  public Rules rules() {
    long id = Current.request().paramLong("post");
    return Rules.of(
        field(UpdatePost_.TITLE, required(), max(255), ModelRules.unique(Post.class).ignore(id)),
        field(UpdatePost_.BODY, required()));
  }
}
