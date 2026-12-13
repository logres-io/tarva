package dev.seroni.validation;

import static dev.seroni.validation.Rule.field;
import static dev.seroni.validation.Rule.required;

import dev.seroni.ValueBased;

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
