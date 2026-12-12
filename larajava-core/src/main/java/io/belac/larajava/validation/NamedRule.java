package io.belac.larajava.validation;

import io.belac.larajava.ValueBased;

/// A built-in rule: its name (for debugging), whether it is implicit, and its check.
@ValueBased
record NamedRule(String name, boolean implicit, Rule check) implements Rule {

  static NamedRule of(String name, Rule check) {
    return new NamedRule(name, false, check);
  }

  static NamedRule implicit(String name, Rule check) {
    return new NamedRule(name, true, check);
  }

  @Override
  public void validate(RuleContext ctx) {
    check.validate(ctx);
  }

  @Override
  public String toString() {
    return name;
  }
}
