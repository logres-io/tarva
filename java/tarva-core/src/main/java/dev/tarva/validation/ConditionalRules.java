package dev.tarva.validation;

import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

/// Implementations of conditional validation rules: `requiredIf`, `requiredUnless`,
/// `prohibitedIf`, `prohibitedUnless`, `acceptedIf`, `declinedIf`, `excludeIf`, and
/// `excludeUnless`.
final class ConditionalRules {

  private ConditionalRules() {}

  // ---- Required ---------------------------------------------------------------------------

  static Rule requiredIf(boolean condition) {
    return condition
        ? NamedRule.implicit("requiredIf", ctx -> checkRequired(ctx, "The :attribute field is required."))
        : PresenceRules.BAIL;
  }

  static Rule requiredIf(BooleanSupplier condition) {
    Objects.requireNonNull(condition, "condition");
    return requiredIf(ctx -> condition.getAsBoolean());
  }

  static Rule requiredIf(Predicate<RuleContext> condition) {
    Objects.requireNonNull(condition, "condition");
    return NamedRule.implicit(
        "requiredIf",
        ctx -> {
          if (condition.test(ctx)) {
            checkRequired(ctx, "The :attribute field is required.");
          }
        });
  }

  static Rule requiredIf(String otherField, String... values) {
    String[] expected = copyValues("requiredIf", values);
    String message =
        "The :attribute field is required when "
            + Messages.label(otherField)
            + " is "
            + String.join(", ", expected)
            + ".";
    return NamedRule.implicit(
        "requiredIf",
        ctx -> {
          if (matchesOther(ctx, otherField, expected)) {
            checkRequired(ctx, message);
          }
        });
  }

  static Rule requiredUnless(boolean condition) {
    return condition
        ? PresenceRules.BAIL
        : NamedRule.implicit("requiredUnless", ctx -> checkRequired(ctx, "The :attribute field is required."));
  }

  static Rule requiredUnless(BooleanSupplier condition) {
    Objects.requireNonNull(condition, "condition");
    return requiredUnless(ctx -> condition.getAsBoolean());
  }

  static Rule requiredUnless(Predicate<RuleContext> condition) {
    Objects.requireNonNull(condition, "condition");
    return NamedRule.implicit(
        "requiredUnless",
        ctx -> {
          if (!condition.test(ctx)) {
            checkRequired(ctx, "The :attribute field is required.");
          }
        });
  }

  static Rule requiredUnless(String otherField, String... values) {
    String[] expected = copyValues("requiredUnless", values);
    String message =
        "The :attribute field is required unless "
            + Messages.label(otherField)
            + " is in "
            + String.join(", ", expected)
            + ".";
    return NamedRule.implicit(
        "requiredUnless",
        ctx -> {
          if (!matchesOther(ctx, otherField, expected)) {
            checkRequired(ctx, message);
          }
        });
  }

  // ---- Prohibited -------------------------------------------------------------------------

  static Rule prohibitedIf(boolean condition) {
    return condition
        ? NamedRule.implicit("prohibitedIf", ctx -> checkProhibited(ctx, "The :attribute field is prohibited."))
        : PresenceRules.BAIL;
  }

  static Rule prohibitedIf(BooleanSupplier condition) {
    Objects.requireNonNull(condition, "condition");
    return prohibitedIf(ctx -> condition.getAsBoolean());
  }

  static Rule prohibitedIf(Predicate<RuleContext> condition) {
    Objects.requireNonNull(condition, "condition");
    return NamedRule.implicit(
        "prohibitedIf",
        ctx -> {
          if (condition.test(ctx)) {
            checkProhibited(ctx, "The :attribute field is prohibited.");
          }
        });
  }

  static Rule prohibitedIf(String otherField, String... values) {
    String[] expected = copyValues("prohibitedIf", values);
    String message =
        "The :attribute field is prohibited when "
            + Messages.label(otherField)
            + " is "
            + String.join(", ", expected)
            + ".";
    return NamedRule.implicit(
        "prohibitedIf",
        ctx -> {
          if (matchesOther(ctx, otherField, expected)) {
            checkProhibited(ctx, message);
          }
        });
  }

  static Rule prohibitedUnless(boolean condition) {
    return condition
        ? PresenceRules.BAIL
        : NamedRule.implicit("prohibitedUnless", ctx -> checkProhibited(ctx, "The :attribute field is prohibited."));
  }

  static Rule prohibitedUnless(BooleanSupplier condition) {
    Objects.requireNonNull(condition, "condition");
    return prohibitedUnless(ctx -> condition.getAsBoolean());
  }

  static Rule prohibitedUnless(Predicate<RuleContext> condition) {
    Objects.requireNonNull(condition, "condition");
    return NamedRule.implicit(
        "prohibitedUnless",
        ctx -> {
          if (!condition.test(ctx)) {
            checkProhibited(ctx, "The :attribute field is prohibited.");
          }
        });
  }

  static Rule prohibitedUnless(String otherField, String... values) {
    String[] expected = copyValues("prohibitedUnless", values);
    String message =
        "The :attribute field is prohibited unless "
            + Messages.label(otherField)
            + " is in "
            + String.join(", ", expected)
            + ".";
    return NamedRule.implicit(
        "prohibitedUnless",
        ctx -> {
          if (!matchesOther(ctx, otherField, expected)) {
            checkProhibited(ctx, message);
          }
        });
  }

  // ---- Accepted / Declined ----------------------------------------------------------------

  static Rule acceptedIf(boolean condition) {
    return condition
        ? NamedRule.implicit("acceptedIf", ctx -> checkAccepted(ctx, "The :attribute field must be accepted."))
        : PresenceRules.BAIL;
  }

  static Rule acceptedIf(BooleanSupplier condition) {
    Objects.requireNonNull(condition, "condition");
    return acceptedIf(ctx -> condition.getAsBoolean());
  }

  static Rule acceptedIf(Predicate<RuleContext> condition) {
    Objects.requireNonNull(condition, "condition");
    return NamedRule.implicit(
        "acceptedIf",
        ctx -> {
          if (condition.test(ctx)) {
            checkAccepted(ctx, "The :attribute field must be accepted.");
          }
        });
  }

  static Rule acceptedIf(String otherField, String... values) {
    String[] expected = copyValues("acceptedIf", values);
    String message =
        "The :attribute field must be accepted when "
            + Messages.label(otherField)
            + " is "
            + String.join(", ", expected)
            + ".";
    return NamedRule.implicit(
        "acceptedIf",
        ctx -> {
          if (matchesOther(ctx, otherField, expected)) {
            checkAccepted(ctx, message);
          }
        });
  }

  static Rule declinedIf(boolean condition) {
    return condition
        ? NamedRule.implicit("declinedIf", ctx -> checkDeclined(ctx, "The :attribute field must be declined."))
        : PresenceRules.BAIL;
  }

  static Rule declinedIf(BooleanSupplier condition) {
    Objects.requireNonNull(condition, "condition");
    return declinedIf(ctx -> condition.getAsBoolean());
  }

  static Rule declinedIf(Predicate<RuleContext> condition) {
    Objects.requireNonNull(condition, "condition");
    return NamedRule.implicit(
        "declinedIf",
        ctx -> {
          if (condition.test(ctx)) {
            checkDeclined(ctx, "The :attribute field must be declined.");
          }
        });
  }

  static Rule declinedIf(String otherField, String... values) {
    String[] expected = copyValues("declinedIf", values);
    String message =
        "The :attribute field must be declined when "
            + Messages.label(otherField)
            + " is "
            + String.join(", ", expected)
            + ".";
    return NamedRule.implicit(
        "declinedIf",
        ctx -> {
          if (matchesOther(ctx, otherField, expected)) {
            checkDeclined(ctx, message);
          }
        });
  }

  // ---- Exclude ----------------------------------------------------------------------------

  static Rule excludeIf(boolean condition) {
    return condition ? new ExcludeRule("excludeIf", ctx -> true) : PresenceRules.BAIL;
  }

  static Rule excludeIf(BooleanSupplier condition) {
    Objects.requireNonNull(condition, "condition");
    return new ExcludeRule("excludeIf", ctx -> condition.getAsBoolean());
  }

  static Rule excludeIf(Predicate<RuleContext> condition) {
    Objects.requireNonNull(condition, "condition");
    return new ExcludeRule("excludeIf", condition);
  }

  static Rule excludeIf(String otherField, String... values) {
    String[] expected = copyValues("excludeIf", values);
    return new ExcludeRule("excludeIf", ctx -> matchesOther(ctx, otherField, expected));
  }

  static Rule excludeUnless(boolean condition) {
    return condition ? PresenceRules.BAIL : new ExcludeRule("excludeUnless", ctx -> true);
  }

  static Rule excludeUnless(BooleanSupplier condition) {
    Objects.requireNonNull(condition, "condition");
    return new ExcludeRule("excludeUnless", ctx -> !condition.getAsBoolean());
  }

  static Rule excludeUnless(Predicate<RuleContext> condition) {
    Objects.requireNonNull(condition, "condition");
    return new ExcludeRule("excludeUnless", ctx -> !condition.test(ctx));
  }

  static Rule excludeUnless(String otherField, String... values) {
    String[] expected = copyValues("excludeUnless", values);
    return new ExcludeRule("excludeUnless", ctx -> !matchesOther(ctx, otherField, expected));
  }

  // ---- Shared checks ----------------------------------------------------------------------

  private static void checkRequired(RuleContext ctx, String message) {
    InputData v = ctx.value();
    if (v == null || v.isEmpty()) {
      ctx.fail(message);
    }
  }

  private static void checkProhibited(RuleContext ctx, String message) {
    InputData v = ctx.value();
    if (v != null && !v.isEmpty()) {
      ctx.fail(message);
    }
  }

  private static void checkAccepted(RuleContext ctx, String message) {
    String t = ctx.text();
    if (t == null || !(t.equals("yes") || t.equals("on") || t.equals("1") || t.equals("true"))) {
      ctx.fail(message);
    }
  }

  private static void checkDeclined(RuleContext ctx, String message) {
    String t = ctx.text();
    if (t == null || !(t.equals("no") || t.equals("off") || t.equals("0") || t.equals("false"))) {
      ctx.fail(message);
    }
  }

  private static boolean matchesOther(RuleContext ctx, String otherField, String[] values) {
    InputData other = ctx.lookup(otherField);
    String text = other == null ? null : other.text();
    if (text == null) {
      return false;
    }
    for (String expected : values) {
      if (text.equals(expected)) {
        return true;
      }
    }
    return false;
  }

  private static String[] copyValues(String ruleName, String[] values) {
    if (values.length == 0) {
      throw new IllegalArgumentException(ruleName + " requires at least one value");
    }
    return values.clone();
  }
}
