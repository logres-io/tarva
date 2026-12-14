package dev.seroni.validation;

import static dev.seroni.validation.Rule.field;
import static dev.seroni.validation.Rule.max;
import static dev.seroni.validation.Rule.min;
import static dev.seroni.validation.Rule.required;

import dev.seroni.ValueBased;
import org.jspecify.annotations.Nullable;

/// The design's example input.
@ValueBased
@Input
public record StorePost(String title, @Nullable String body, Sometimes<Integer> votes)
    implements FormRequest {

  @Override
  public Authorization authorize() {
    return Authorization.allow();
  }

  @Override
  public Rules rules() {
    return Rules.of(
        field(StorePost_.TITLE, required(), max(255)),
        field(StorePost_.BODY, required()),
        field(StorePost_.VOTES, required(), min(0)));
  }
}
