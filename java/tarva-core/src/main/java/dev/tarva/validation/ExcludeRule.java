package dev.tarva.validation;

import java.util.function.Predicate;

/// Rule that excludes a field from validation (skipping all other rules on the field) when its
/// predicate matches.
final class ExcludeRule implements Rule {

  private final String name;
  private final Predicate<RuleContext> predicate;

  ExcludeRule(String name, Predicate<RuleContext> predicate) {
    this.name = name;
    this.predicate = predicate;
  }

  boolean shouldExclude(RuleContext ctx) {
    return predicate.test(ctx);
  }

  @Override
  public boolean implicit() {
    return true;
  }

  @Override
  public void validate(RuleContext ctx) {
    if (predicate.test(ctx)) {
      ctx.exclude();
    }
  }

  @Override
  public String toString() {
    return name;
  }
}
