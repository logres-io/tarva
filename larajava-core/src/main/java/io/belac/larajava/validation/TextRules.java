package io.belac.larajava.validation;

import java.util.function.IntPredicate;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;

/// Rules on text and choices: `in`, `notIn`, `confirmed`, `same`, `different`, the character
/// classes, `startsWith` and friends, `distinct` and `custom`. Checked character by character,
/// with no regular expressions.
final class TextRules {

  static final Rule CONFIRMED = NamedRule.of("confirmed", ctx -> {
    InputData other = ctx.lookup(ctx.attribute() + "_confirmation");
    InputData value = ctx.value();
    if (other == null || value == null || !value.sameScalar(other)) {
      ctx.fail("The :attribute field confirmation does not match.");
    }
  });

  static final Rule ALPHA = chars("alpha", TextRules::isLetterOrMark,
      "The :attribute field must only contain letters.");
  static final Rule ALPHA_NUM = chars("alphaNum",
      cp -> isLetterOrMark(cp) || isNumber(cp),
      "The :attribute field must only contain letters and numbers.");
  static final Rule ALPHA_DASH = chars("alphaDash",
      cp -> isLetterOrMark(cp) || isNumber(cp) || cp == '-' || cp == '_',
      "The :attribute field must only contain letters, numbers, dashes, and underscores.");
  static final Rule ASCII = chars("ascii", cp -> cp < 128,
      "The :attribute field must only contain single-byte alphanumeric characters and symbols.");
  static final Rule LOWERCASE = chars("lowercase", cp -> Character.toLowerCase(cp) == cp,
      "The :attribute field must be lowercase.");
  static final Rule UPPERCASE = chars("uppercase", cp -> Character.toUpperCase(cp) == cp,
      "The :attribute field must be uppercase.");

  /// Inside `each`, an item equal to another item of the list; elsewhere, a list with two equal
  /// items.
  static final Rule DISTINCT = NamedRule.of("distinct", ctx -> {
    InputData list = ctx.parent();
    InputData value = ctx.value();
    if (value == null) {
      return;
    }
    if (list != null) {
      for (int j = 0; j < list.size(); j++) {
        InputData other = list.item(j);
        if (j != ctx.index() && other != null && value.sameScalar(other)) {
          ctx.fail("The :attribute field has a duplicate value.");
          return;
        }
      }
    } else if (value.isList()) {
      for (int i = 0; i < value.size(); i++) {
        for (int j = i + 1; j < value.size(); j++) {
          InputData a = value.item(i);
          InputData b = value.item(j);
          if (a != null && b != null && a.sameScalar(b)) {
            ctx.fail("The :attribute field has a duplicate value.");
            return;
          }
        }
      }
    }
  });

  private TextRules() {}

  /// The value (or, for a list, every item) is one of `values`; with `negate`, none is.
  static Rule in(String name, String[] values, boolean negate) {
    return NamedRule.of(name, ctx -> {
      InputData v = ctx.value();
      if (v == null) {
        return;
      }
      boolean ok;
      if (v.isList()) {
        ok = true;
        for (int i = 0; i < v.size() && ok; i++) {
          InputData item = v.item(i);
          ok = item != null && contains(values, item.text()) != negate;
        }
      } else {
        ok = contains(values, v.text()) != negate;
      }
      if (!ok) {
        ctx.fail(Messages.INVALID);
      }
    });
  }

  static Rule same(String other) {
    String shown = Messages.label(other);
    return NamedRule.of("same", ctx -> {
      InputData o = ctx.lookup(other);
      InputData v = ctx.value();
      if (o == null || v == null || !v.sameScalar(o)) {
        ctx.fail("The :attribute field must match " + shown + ".");
      }
    });
  }

  static Rule different(String other) {
    String shown = Messages.label(other);
    return NamedRule.of("different", ctx -> {
      InputData o = ctx.lookup(other);
      InputData v = ctx.value();
      if (o != null && v != null && v.sameScalar(o)) {
        ctx.fail("The :attribute field and " + shown + " must be different.");
      }
    });
  }

  /// `startsWith`, `endsWith` and their negations; `start` picks the end, `negate` the sense.
  static Rule affix(String name, String[] values, boolean start, boolean negate, String message) {
    String shown = message.replace(":values", Messages.join(values));
    return NamedRule.of(name, ctx -> {
      String t = ctx.text();
      boolean any = false;
      for (int i = 0; t != null && i < values.length && !any; i++) {
        any = start ? t.startsWith(values[i]) : t.endsWith(values[i]);
      }
      if (t == null || any == negate) {
        ctx.fail(shown);
      }
    });
  }

  static Rule custom(String name, Predicate<? super String> check, String message) {
    return NamedRule.of(name, ctx -> {
      String t = ctx.text();
      if (t == null || !check.test(t)) {
        ctx.fail(message);
      }
    });
  }

  /// Every code point of the text passes `test`.
  private static Rule chars(String name, IntPredicate test, String message) {
    return NamedRule.of(name, ctx -> {
      String t = ctx.text();
      if (t == null || !all(t, test)) {
        ctx.fail(message);
      }
    });
  }

  private static boolean all(String t, IntPredicate test) {
    for (int i = 0; i < t.length(); ) {
      int cp = t.codePointAt(i);
      if (!test.test(cp)) {
        return false;
      }
      i += Character.charCount(cp);
    }
    return true;
  }

  private static boolean contains(String[] values, @Nullable String t) {
    if (t == null) {
      return false;
    }
    for (String v : values) {
      if (v.equals(t)) {
        return true;
      }
    }
    return false;
  }

  /// Unicode `\pL` or `\pM`.
  private static boolean isLetterOrMark(int cp) {
    if (Character.isLetter(cp)) {
      return true;
    }
    int type = Character.getType(cp);
    return type == Character.NON_SPACING_MARK || type == Character.ENCLOSING_MARK
        || type == Character.COMBINING_SPACING_MARK;
  }

  /// Unicode `\pN`.
  private static boolean isNumber(int cp) {
    int type = Character.getType(cp);
    return type == Character.DECIMAL_DIGIT_NUMBER || type == Character.LETTER_NUMBER
        || type == Character.OTHER_NUMBER;
  }
}
