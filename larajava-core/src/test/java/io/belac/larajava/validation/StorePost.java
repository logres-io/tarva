package io.belac.larajava.validation;

import static io.belac.larajava.validation.Rule.field;
import static io.belac.larajava.validation.Rule.max;
import static io.belac.larajava.validation.Rule.min;
import static io.belac.larajava.validation.Rule.required;

import io.belac.larajava.ValueBased;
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
