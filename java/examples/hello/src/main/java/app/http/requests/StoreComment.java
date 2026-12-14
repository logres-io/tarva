package app.http.requests;

import static dev.seroni.validation.Rule.field;
import static dev.seroni.validation.Rule.required;

import app.models.User;
import dev.seroni.database.validation.ModelRules;
import dev.seroni.validation.Authorization;
import dev.seroni.validation.FormRequest;
import dev.seroni.validation.Input;
import dev.seroni.validation.Rules;

/// The body of `POST /api/posts/{post}/comments`.
@Input
public record StoreComment(String body, long userId) implements FormRequest {

  @Override
  public Authorization authorize() {
    return Authorization.allow();
  }

  @Override
  public Rules rules() {
    return Rules.of(
        field(StoreComment_.BODY, required()),
        field(StoreComment_.USER_ID, required(), ModelRules.exists(User.class)));
  }
}
