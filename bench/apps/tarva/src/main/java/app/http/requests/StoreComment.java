package app.http.requests;

import static dev.tarva.validation.Rule.field;
import static dev.tarva.validation.Rule.required;

import app.models.User;
import dev.tarva.database.validation.ModelRules;
import dev.tarva.validation.Authorization;
import dev.tarva.validation.FormRequest;
import dev.tarva.validation.Input;
import dev.tarva.validation.Rules;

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
