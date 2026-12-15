package dev.tarva.session;

import static dev.tarva.validation.Rule.field;
import static dev.tarva.validation.Rule.min;
import static dev.tarva.validation.Rule.required;

import dev.tarva.validation.Authorization;
import dev.tarva.validation.FormRequest;
import dev.tarva.validation.Input;
import dev.tarva.validation.Rule;
import dev.tarva.validation.Rules;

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
