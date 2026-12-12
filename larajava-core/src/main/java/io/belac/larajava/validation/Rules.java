package io.belac.larajava.validation;

import io.belac.larajava.ValueBased;
import java.util.List;

/// The rules of an input: one [FieldRules] per field, checked in order.
@ValueBased
public record Rules(List<FieldRules> fields) {

  private static final Rules NONE = new Rules(List.of());

  /// The fields, copied.
  public Rules {
    fields = List.copyOf(fields);
  }

  /// `Rules.of(field(StorePost_.TITLE, required(), max(255)), ...)`.
  public static Rules of(FieldRules... fields) {
    return new Rules(List.of(fields));
  }

  /// No rules: binding alone checks the input's types and required fields.
  public static Rules none() {
    return NONE;
  }
}
