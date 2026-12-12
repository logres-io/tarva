package io.belac.larajava.database.validation;

import io.belac.larajava.validation.Rule;
import io.belac.larajava.validation.RuleContext;
import org.jspecify.annotations.Nullable;

/// Laravel's `exists`: a row of the table has the field's value. Made by
/// [DatabaseRules#exists] and [ModelRules#exists]; immutable, each method returns a copy.
///
/// Fails with `The selected :attribute is invalid.`. Runs one `exists` query with every value
/// bound, and none when the field is absent, null, or already invalid.
public final class ExistsRule implements Rule {

  private final Lookup lookup;

  ExistsRule(Lookup lookup) {
    this.lookup = lookup;
  }

  /// Does not count the row with this key (or this model's key).
  public ExistsRule ignore(Object idOrModel) {
    return new ExistsRule(lookup.ignoring(idOrModel));
  }

  /// Does not count the row whose `idColumn` is `id`.
  public ExistsRule ignore(Object id, String idColumn) {
    return new ExistsRule(lookup.ignoring(id, idColumn));
  }

  /// Only rows where `column` is `value` (null means `is null`) count.
  public ExistsRule where(String column, @Nullable Object value) {
    return new ExistsRule(lookup.where(column, value));
  }

  @Override
  public void validate(RuleContext ctx) {
    if (!lookup.matches(ctx)) {
      ctx.fail("The selected :attribute is invalid.");
    }
  }

  @Override
  public String toString() {
    return "exists";
  }
}
