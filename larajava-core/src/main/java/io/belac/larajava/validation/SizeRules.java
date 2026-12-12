package io.belac.larajava.validation;

import java.math.BigDecimal;

/// Rules on sizes and numbers: `min`, `max`, `between`, `size`, `gt`, `gte`, `lt`, `lte`,
/// `digits`, `digitsBetween`, `multipleOf`, `decimal`. Sizes are characters for strings, the
/// value for numeric fields and the item count for lists, with Laravel's message for each.
final class SizeRules {

  private SizeRules() {}

  static Rule min(double min) {
    String shown = Messages.number(min);
    return NamedRule.of("min", ctx -> {
      if (ctx.size() < min) {
        fail(ctx, "The :attribute field must be at least :min.",
            "The :attribute field must be at least :min characters.",
            "The :attribute field must have at least :min items.", ":min", shown);
      }
    });
  }

  static Rule max(double max) {
    String shown = Messages.number(max);
    return NamedRule.of("max", ctx -> {
      if (ctx.size() > max) {
        fail(ctx, "The :attribute field must not be greater than :max.",
            "The :attribute field must not be greater than :max characters.",
            "The :attribute field must not have more than :max items.", ":max", shown);
      }
    });
  }

  static Rule between(double min, double max) {
    String shownMin = Messages.number(min);
    String shownMax = Messages.number(max);
    return NamedRule.of("between", ctx -> {
      double size = ctx.size();
      if (size < min || size > max) {
        String template = pick(ctx, "The :attribute field must be between :min and :max.",
            "The :attribute field must be between :min and :max characters.",
            "The :attribute field must have between :min and :max items.");
        ctx.fail(template.replace(":min", shownMin).replace(":max", shownMax));
      }
    });
  }

  static Rule size(double size) {
    String shown = Messages.number(size);
    return NamedRule.of("size", ctx -> {
      if (ctx.size() != size) {
        fail(ctx, "The :attribute field must be :size.",
            "The :attribute field must be :size characters.",
            "The :attribute field must contain :size items.", ":size", shown);
      }
    });
  }

  static Rule gt(String other) {
    return compare("gt", other, 1, false,
        "The :attribute field must be greater than :value.",
        "The :attribute field must be greater than :value characters.",
        "The :attribute field must have more than :value items.");
  }

  static Rule gte(String other) {
    return compare("gte", other, 1, true,
        "The :attribute field must be greater than or equal to :value.",
        "The :attribute field must be greater than or equal to :value characters.",
        "The :attribute field must have :value items or more.");
  }

  static Rule lt(String other) {
    return compare("lt", other, -1, false,
        "The :attribute field must be less than :value.",
        "The :attribute field must be less than :value characters.",
        "The :attribute field must have less than :value items.");
  }

  static Rule lte(String other) {
    return compare("lte", other, -1, true,
        "The :attribute field must be less than or equal to :value.",
        "The :attribute field must be less than or equal to :value characters.",
        "The :attribute field must not have more than :value items.");
  }

  /// Compares this field's size with another field's (of the same kind), or with a number
  /// when `other` is one and no such field was sent. `sign` is 1 for greater, -1 for less.
  private static Rule compare(
      String name, String other, int sign, boolean orEqual, String numeric, String string,
      String array) {
    boolean literal = Numbers.isNumeric(other);
    double literalValue = literal ? Double.parseDouble(other) : 0;
    return NamedRule.of(name, ctx -> {
      InputData o = ctx.lookup(other);
      double theirs;
      String shown;
      if (o == null || o.isNull()) {
        if (!literal || !ctx.type().numeric()) {
          fail(ctx, numeric, string, array, ":value", other);
          return;
        }
        theirs = literalValue;
        shown = other;
      } else {
        FieldType theirType = ctx.typeOf(other);
        if (kind(theirType) != kind(ctx.type())) {
          fail(ctx, numeric, string, array, ":value", other);
          return;
        }
        theirs = RuleContext.size(o, theirType);
        shown = Messages.number(theirs);
      }
      int c = Double.compare(ctx.size(), theirs);
      if (!(c * sign > 0 || (orEqual && c == 0))) {
        fail(ctx, numeric, string, array, ":value", shown);
      }
    });
  }

  static Rule digits(int digits) {
    return NamedRule.of("digits", ctx -> {
      String t = ctx.text();
      if (t == null || !Numbers.isDigits(t) || t.length() != digits) {
        ctx.fail("The :attribute field must be " + digits + " digits.");
      }
    });
  }

  static Rule digitsBetween(int min, int max) {
    return NamedRule.of("digitsBetween", ctx -> {
      String t = ctx.text();
      if (t == null || !Numbers.isDigits(t) || t.length() < min || t.length() > max) {
        ctx.fail("The :attribute field must be between " + min + " and " + max + " digits.");
      }
    });
  }

  static Rule multipleOf(BigDecimal divisor, String shown) {
    return NamedRule.of("multipleOf", ctx -> {
      String t = ctx.text();
      boolean ok = t != null && Numbers.isNumeric(t) && divisor.signum() != 0
          && new BigDecimal(t.startsWith("+") ? t.substring(1) : t)
              .remainder(divisor).signum() == 0;
      if (!ok) {
        ctx.fail("The :attribute field must be a multiple of " + shown + ".");
      }
    });
  }

  static Rule decimal(int min, int max, String shown) {
    return NamedRule.of("decimal", ctx -> {
      String t = ctx.text();
      int places = t == null || !Numbers.isNumeric(t) ? -1 : Numbers.decimalPlaces(t);
      if (places < min || places > max) {
        ctx.fail("The :attribute field must have " + shown + " decimal places.");
      }
    });
  }

  /// 0 for text, 1 for numbers, 2 for lists and objects.
  private static int kind(FieldType type) {
    return type.countable() ? 2 : type.numeric() ? 1 : 0;
  }

  private static String pick(RuleContext ctx, String numeric, String string, String array) {
    return switch (kind(ctx.type())) {
      case 1 -> numeric;
      case 2 -> array;
      default -> string;
    };
  }

  private static void fail(
      RuleContext ctx, String numeric, String string, String array, String placeholder,
      String shown) {
    ctx.fail(pick(ctx, numeric, string, array).replace(placeholder, shown));
  }
}
