package io.belac.larajava.database.validation;

import io.belac.larajava.ValueBased;
import io.belac.larajava.validation.Authorization;
import io.belac.larajava.validation.FormRequest;
import io.belac.larajava.validation.Input;
import io.belac.larajava.validation.Rules;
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
