package io.belac.larajava.session;

import static io.belac.larajava.validation.Rule.field;
import static io.belac.larajava.validation.Rule.min;
import static io.belac.larajava.validation.Rule.required;

import io.belac.larajava.validation.Authorization;
import io.belac.larajava.validation.FormRequest;
import io.belac.larajava.validation.Input;
import io.belac.larajava.validation.Rule;
import io.belac.larajava.validation.Rules;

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
