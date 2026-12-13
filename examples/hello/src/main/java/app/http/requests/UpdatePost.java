package app.http.requests;

import static dev.seroni.validation.Rule.field;
import static dev.seroni.validation.Rule.max;
import static dev.seroni.validation.Rule.required;

import app.models.Post;
import dev.seroni.database.validation.ModelRules;
import dev.seroni.foundation.Current;
import dev.seroni.validation.Authorization;
import dev.seroni.validation.FormRequest;
import dev.seroni.validation.Input;
import dev.seroni.validation.Rules;
import dev.seroni.validation.Sometimes;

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
