package io.belac.larajava.database.validation;

import io.belac.larajava.validation.Rule;
import io.belac.larajava.validation.RuleContext;
import org.jspecify.annotations.Nullable;

/// Laravel's `unique`: no row of the table has the field's value. Made by
/// [DatabaseRules#unique] and [ModelRules#unique]; immutable, each method returns a copy.
///
/// Fails with `The :attribute has already been taken.`. Runs one `exists` query with every
/// value bound, and none when the field is absent, null, or already invalid.
public final class UniqueRule implements Rule {

  private final Lookup lookup;

  UniqueRule(Lookup lookup) {
    this.lookup = lookup;
  }

  /// Leaves out the row with this key (or this model's key): the row being updated.
  public UniqueRule ignore(Object idOrModel) {
    return new UniqueRule(lookup.ignoring(idOrModel));
  }

  /// Leaves out the row whose `idColumn` is `id`.
  public UniqueRule ignore(Object id, String idColumn) {
    return new UniqueRule(lookup.ignoring(id, idColumn));
  }

  /// Only rows where `column` is `value` (null means `is null`) count.
  public UniqueRule where(String column, @Nullable Object value) {
    return new UniqueRule(lookup.where(column, value));
  }

  /// Compares ignoring case (`lower(column) = lower(?)`).
  public UniqueRule ignoreCase() {
    return new UniqueRule(lookup.ignoringCase());
  }

  @Override
  public void validate(RuleContext ctx) {
    if (lookup.matches(ctx)) {
      ctx.fail("The :attribute has already been taken.");
    }
  }

  @Override
  public String toString() {
    return "unique";
  }
}
