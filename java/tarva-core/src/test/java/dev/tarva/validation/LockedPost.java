package dev.tarva.validation;

import static dev.tarva.validation.Rule.field;
import static dev.tarva.validation.Rule.required;

import dev.tarva.ValueBased;

/// An input nobody may send.
@ValueBased
@Input
public record LockedPost(String title) implements FormRequest {

  @Override
  public Authorization authorize() {
    return Authorization.allow(false);
  }

  @Override
  public Rules rules() {
    return Rules.of(field(LockedPost_.TITLE, required()));
  }
}
