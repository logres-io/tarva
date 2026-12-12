package io.belac.larajava.validation;

import static io.belac.larajava.validation.Rule.field;
import static io.belac.larajava.validation.Rule.required;

import io.belac.larajava.ValueBased;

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
