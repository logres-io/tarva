package io.belac.larajava.validation;

import io.belac.larajava.ValueBased;
import java.util.List;

/// The rules of one field, made by [Rule#field]. The name may be dotted (`author.name`,
/// `items.0.quantity`) to reach into nested inputs and lists.
@ValueBased
public record FieldRules(String name, List<Rule> rules) {

  /// The rules, copied.
  public FieldRules {
    rules = List.copyOf(rules);
  }

  @Override
  public String toString() {
    return name + ": " + rules;
  }
}
