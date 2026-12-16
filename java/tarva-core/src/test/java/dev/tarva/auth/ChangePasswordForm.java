package dev.tarva.auth;

import static dev.tarva.validation.Rule.field;
import static dev.tarva.validation.Rule.min;
import static dev.tarva.validation.Rule.required;

import dev.tarva.ValueBased;
import dev.tarva.validation.Authorization;
import dev.tarva.validation.FormRequest;
import dev.tarva.validation.Input;
import dev.tarva.validation.Rules;

/// Sample password-change form exercising [Auth#currentPasswordRule()].
@ValueBased
@Input
public record ChangePasswordForm(String currentPassword, String newPassword)
    implements FormRequest {

  @Override
  public Authorization authorize() {
    return Authorization.allow();
  }

  @Override
  public Rules rules() {
    return Rules.of(
        field(ChangePasswordForm_.CURRENT_PASSWORD, required(), Auth.currentPasswordRule()),
        field(ChangePasswordForm_.NEW_PASSWORD, required(), min(8)));
  }
}
