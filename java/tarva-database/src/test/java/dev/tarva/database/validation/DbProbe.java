package dev.tarva.database.validation;

import dev.tarva.ValueBased;
import dev.tarva.validation.Authorization;
import dev.tarva.validation.FormRequest;
import dev.tarva.validation.Input;
import dev.tarva.validation.Rules;
import org.jspecify.annotations.Nullable;

/// An input whose rules are whatever the test binds to [#RULES].
@ValueBased
@Input
public record DbProbe(@Nullable String email, @Nullable Long memberId, @Nullable String name)
    implements FormRequest {

  /// The rules of the probe being run.
  static final ScopedValue<Rules> RULES = ScopedValue.newInstance();

  @Override
  public Authorization authorize() {
    return Authorization.allow();
  }

  @Override
  public Rules rules() {
    return RULES.get();
  }
}
