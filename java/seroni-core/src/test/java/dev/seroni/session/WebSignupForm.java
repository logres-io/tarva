package dev.seroni.session;

import static dev.seroni.validation.Rule.field;
import static dev.seroni.validation.Rule.min;
import static dev.seroni.validation.Rule.required;

import dev.seroni.validation.Authorization;
import dev.seroni.validation.FormRequest;
import dev.seroni.validation.Input;
import dev.seroni.validation.Rule;
import dev.seroni.validation.Rules;

/// Sample web form input for testing validation redirect-back with errors and old input.
@Input
public record WebSignupForm(String email, String password) implements FormRequest {

  @Override
  public Authorization authorize() {
    return Authorization.allow();
  }

  @Override
  public Rules rules() {
    return Rules.of(
        field(WebSignupForm_.EMAIL, required(), Rule.email()),
        field(WebSignupForm_.PASSWORD, required(), min(8)));
  }
}
