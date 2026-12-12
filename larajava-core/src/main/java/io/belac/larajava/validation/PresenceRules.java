package io.belac.larajava.validation;

/// `required`, `filled`, `present`, `missing`, `prohibited`, `accepted`, `declined` and `bail`.
/// All but `bail` are implicit: they run on absent and null values too. Each is one shared
/// instance.
final class PresenceRules {

  static final Rule REQUIRED = NamedRule.implicit("required", ctx -> {
    InputData v = ctx.value();
    if (v == null || v.isEmpty()) {
      ctx.fail("The :attribute field is required.");
    }
  });

  static final Rule FILLED = NamedRule.implicit("filled", ctx -> {
    InputData v = ctx.value();
    if (v != null && v.isEmpty()) {
      ctx.fail("The :attribute field must have a value.");
    }
  });

  static final Rule PRESENT = NamedRule.implicit("present", ctx -> {
    if (!ctx.present()) {
      ctx.fail("The :attribute field must be present.");
    }
  });

  static final Rule MISSING = NamedRule.implicit("missing", ctx -> {
    if (ctx.present()) {
      ctx.fail("The :attribute field must be missing.");
    }
  });

  static final Rule PROHIBITED = NamedRule.implicit("prohibited", ctx -> {
    InputData v = ctx.value();
    if (v != null && !v.isEmpty()) {
      ctx.fail("The :attribute field is prohibited.");
    }
  });

  /// `yes`, `on`, `1`, `true` (and JSON `1` and `true`), as Laravel accepts them.
  static final Rule ACCEPTED = NamedRule.implicit("accepted", ctx -> {
    String t = ctx.text();
    if (t == null || !(t.equals("yes") || t.equals("on") || t.equals("1") || t.equals("true"))) {
      ctx.fail("The :attribute field must be accepted.");
    }
  });

  /// `no`, `off`, `0`, `false` (and JSON `0` and `false`).
  static final Rule DECLINED = NamedRule.implicit("declined", ctx -> {
    String t = ctx.text();
    if (t == null || !(t.equals("no") || t.equals("off") || t.equals("0") || t.equals("false"))) {
      ctx.fail("The :attribute field must be declined.");
    }
  });

  /// Does nothing: every field already stops at its first failure.
  static final Rule BAIL = NamedRule.of("bail", ctx -> {});

  private PresenceRules() {}
}
