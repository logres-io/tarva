package app.http.requests;

import static dev.tarva.validation.Rule.field;
import static dev.tarva.validation.Rule.max;
import static dev.tarva.validation.Rule.required;

import app.models.Post;
import dev.tarva.database.validation.ModelRules;
import dev.tarva.foundation.Current;
import dev.tarva.validation.Authorization;
import dev.tarva.validation.FormRequest;
import dev.tarva.validation.Input;
import dev.tarva.validation.Rules;
import dev.tarva.validation.Sometimes;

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
