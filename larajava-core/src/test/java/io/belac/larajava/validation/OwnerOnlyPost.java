package io.belac.larajava.validation;

import io.belac.larajava.ValueBased;

/// An input only its owner may send; authorization reads the bound record.
@ValueBased
@Input
public record OwnerOnlyPost(long ownerId, String title) implements FormRequest {

  @Override
  public Authorization authorize() {
    return ownerId == 1 ? Authorization.allow() : Authorization.deny("Only the owner may post.");
  }

  @Override
  public Rules rules() {
    return Rules.none();
  }
}
