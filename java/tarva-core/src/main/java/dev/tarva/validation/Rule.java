package dev.tarva.validation;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/// A validation rule, and (as static methods, for `import static
/// dev.tarva.validation.Rule.*`) every built-in rule.
///
/// ```java
/// Rules.of(
///     field(StorePost_.TITLE, required(), max(255)),
///     field(StorePost_.TAGS, each(distinct(), alphaDash())));
/// ```
///
/// Implement it for a rule of your own (the database rules do): read the field from the
/// [RuleContext] and call [RuleContext#fail] with a message. A rule is an immutable value,
/// made once per `rules()` call; anything expensive (a pattern, a parsed date) is prepared when
/// it is made, not when it runs.
@FunctionalInterface
public interface Rule {

  /// Checks the field in `ctx`, calling [RuleContext#fail] when it does not pass.
  void validate(RuleContext ctx);

  /// Whether the rule also runs when the field is absent or null, as `required` does. Other
  /// rules are skipped then.
  default boolean implicit() {
    return false;
  }

  // ---- Structure --------------------------------------------------------------------------

  /// The rules of a field, by its input name; use the generated constants
  /// (`StorePost_.TITLE`). Dotted names reach into nested inputs and list items.
  static FieldRules field(String name, Rule... rules) {
    return new FieldRules(name, List.of(rules));
  }

  /// Accepted for parity with Laravel: every field already stops at its first failure.
  static Rule bail() {
    return PresenceRules.BAIL;
  }

  /// The rules, only when `condition` holds.
  static Rule when(boolean condition, Rule... rules) {
    if (!condition) {
      return PresenceRules.BAIL;
    }
    List<Rule> list = List.of(rules);
    boolean implicit = false;
    for (Rule r : list) {
      implicit |= r.implicit();
    }
    return new NamedRule("when", implicit, ctx -> ctx.runAll(list));
  }

  /// The rules for each item of a list, keyed `tags.0`, `tags.1`, ….
  static Rule each(Rule... rules) {
    List<Rule> list = List.of(rules);
    return NamedRule.of("each", ctx -> ctx.each(list));
  }

  /// Field rules for each object of a list of inputs, keyed `items.0.quantity`, ….
  static Rule each(FieldRules... fields) {
    List<FieldRules> list = List.of(fields);
    return NamedRule.of("each", ctx -> ctx.eachField(list));
  }

  /// Inside [#each(Rule...)]: no other item equals this one.
  static Rule distinct() {
    return TextRules.DISTINCT;
  }

  /// A check of your own on the text of the value. `message` may use `:attribute`; `name` is
  /// shown when debugging.
  static Rule custom(String name, Predicate<? super String> check, String message) {
    return TextRules.custom(name, check, message);
  }

  // ---- Presence ---------------------------------------------------------------------------

  /// Present, not null, and not an empty list or object.
  static Rule required() {
    return PresenceRules.REQUIRED;
  }

  /// When present, not null and not empty.
  static Rule filled() {
    return PresenceRules.FILLED;
  }

  /// Present, even as null.
  static Rule present() {
    return PresenceRules.PRESENT;
  }

  /// Not present at all.
  static Rule missing() {
    return PresenceRules.MISSING;
  }

  /// Absent, null or empty.
  static Rule prohibited() {
    return PresenceRules.PROHIBITED;
  }

  /// `yes`, `on`, `1` or `true`.
  static Rule accepted() {
    return PresenceRules.ACCEPTED;
  }

  /// `no`, `off`, `0` or `false`.
  static Rule declined() {
    return PresenceRules.DECLINED;
  }

  // ---- Conditional presence & exclusion ---------------------------------------------------

  /// Required when `condition` is `true`.
  static Rule requiredIf(boolean condition) {
    return ConditionalRules.requiredIf(condition);
  }

  /// Required when `condition` evaluates to `true`.
  static Rule requiredIf(BooleanSupplier condition) {
    return ConditionalRules.requiredIf(condition);
  }

  /// Required when `condition` holds for the current [RuleContext].
  static Rule requiredIf(Predicate<RuleContext> condition) {
    return ConditionalRules.requiredIf(condition);
  }

  /// Required when `otherField` equals one of `values`.
  static Rule requiredIf(String otherField, String... values) {
    return ConditionalRules.requiredIf(otherField, values);
  }

  /// Required unless `condition` is `true`.
  static Rule requiredUnless(boolean condition) {
    return ConditionalRules.requiredUnless(condition);
  }

  /// Required unless `condition` evaluates to `true`.
  static Rule requiredUnless(BooleanSupplier condition) {
    return ConditionalRules.requiredUnless(condition);
  }

  /// Required unless `condition` holds for the current [RuleContext].
  static Rule requiredUnless(Predicate<RuleContext> condition) {
    return ConditionalRules.requiredUnless(condition);
  }

  /// Required unless `otherField` equals one of `values`.
  static Rule requiredUnless(String otherField, String... values) {
    return ConditionalRules.requiredUnless(otherField, values);
  }

  /// Prohibited when `condition` is `true`.
  static Rule prohibitedIf(boolean condition) {
    return ConditionalRules.prohibitedIf(condition);
  }

  /// Prohibited when `condition` evaluates to `true`.
  static Rule prohibitedIf(BooleanSupplier condition) {
    return ConditionalRules.prohibitedIf(condition);
  }

  /// Prohibited when `condition` holds for the current [RuleContext].
  static Rule prohibitedIf(Predicate<RuleContext> condition) {
    return ConditionalRules.prohibitedIf(condition);
  }

  /// Prohibited when `otherField` equals one of `values`.
  static Rule prohibitedIf(String otherField, String... values) {
    return ConditionalRules.prohibitedIf(otherField, values);
  }

  /// Prohibited unless `condition` is `true`.
  static Rule prohibitedUnless(boolean condition) {
    return ConditionalRules.prohibitedUnless(condition);
  }

  /// Prohibited unless `condition` evaluates to `true`.
  static Rule prohibitedUnless(BooleanSupplier condition) {
    return ConditionalRules.prohibitedUnless(condition);
  }

  /// Prohibited unless `condition` holds for the current [RuleContext].
  static Rule prohibitedUnless(Predicate<RuleContext> condition) {
    return ConditionalRules.prohibitedUnless(condition);
  }

  /// Prohibited unless `otherField` equals one of `values`.
  static Rule prohibitedUnless(String otherField, String... values) {
    return ConditionalRules.prohibitedUnless(otherField, values);
  }

  /// Accepted (`yes`, `on`, `1`, `true`) when `condition` is `true`.
  static Rule acceptedIf(boolean condition) {
    return ConditionalRules.acceptedIf(condition);
  }

  /// Accepted when `condition` evaluates to `true`.
  static Rule acceptedIf(BooleanSupplier condition) {
    return ConditionalRules.acceptedIf(condition);
  }

  /// Accepted when `condition` holds for the current [RuleContext].
  static Rule acceptedIf(Predicate<RuleContext> condition) {
    return ConditionalRules.acceptedIf(condition);
  }

  /// Accepted when `otherField` equals one of `values`.
  static Rule acceptedIf(String otherField, String... values) {
    return ConditionalRules.acceptedIf(otherField, values);
  }

  /// Declined (`no`, `off`, `0`, `false`) when `condition` is `true`.
  static Rule declinedIf(boolean condition) {
    return ConditionalRules.declinedIf(condition);
  }

  /// Declined when `condition` evaluates to `true`.
  static Rule declinedIf(BooleanSupplier condition) {
    return ConditionalRules.declinedIf(condition);
  }

  /// Declined when `condition` holds for the current [RuleContext].
  static Rule declinedIf(Predicate<RuleContext> condition) {
    return ConditionalRules.declinedIf(condition);
  }

  /// Declined when `otherField` equals one of `values`.
  static Rule declinedIf(String otherField, String... values) {
    return ConditionalRules.declinedIf(otherField, values);
  }

  /// Excludes the field from validation (skipping all other rules) when `condition` is `true`.
  static Rule excludeIf(boolean condition) {
    return ConditionalRules.excludeIf(condition);
  }

  /// Excludes the field from validation when `condition` evaluates to `true`.
  static Rule excludeIf(BooleanSupplier condition) {
    return ConditionalRules.excludeIf(condition);
  }

  /// Excludes the field from validation when `condition` holds for the current [RuleContext].
  static Rule excludeIf(Predicate<RuleContext> condition) {
    return ConditionalRules.excludeIf(condition);
  }

  /// Excludes the field from validation when `otherField` equals one of `values`.
  static Rule excludeIf(String otherField, String... values) {
    return ConditionalRules.excludeIf(otherField, values);
  }

  /// Excludes the field from validation unless `condition` is `true`.
  static Rule excludeUnless(boolean condition) {
    return ConditionalRules.excludeUnless(condition);
  }

  /// Excludes the field from validation unless `condition` evaluates to `true`.
  static Rule excludeUnless(BooleanSupplier condition) {
    return ConditionalRules.excludeUnless(condition);
  }

  /// Excludes the field from validation unless `condition` holds for the current [RuleContext].
  static Rule excludeUnless(Predicate<RuleContext> condition) {
    return ConditionalRules.excludeUnless(condition);
  }

  /// Excludes the field from validation unless `otherField` equals one of `values`.
  static Rule excludeUnless(String otherField, String... values) {
    return ConditionalRules.excludeUnless(otherField, values);
  }

  // ---- Sizes ------------------------------------------------------------------------------

  /// At least `min` characters, items, or (for a number) in value.
  static Rule min(long min) {
    return SizeRules.min(min);
  }

  /// [#min(long)] with a fractional limit.
  static Rule min(double min) {
    return SizeRules.min(min);
  }

  /// At most `max` characters, items, or (for a number) in value.
  static Rule max(long max) {
    return SizeRules.max(max);
  }

  /// [#max(long)] with a fractional limit.
  static Rule max(double max) {
    return SizeRules.max(max);
  }

  /// Between `min` and `max` (inclusive) characters, items, or in value.
  static Rule between(long min, long max) {
    return SizeRules.between(min, max);
  }

  /// [#between(long, long)] with fractional limits.
  static Rule between(double min, double max) {
    return SizeRules.between(min, max);
  }

  /// Exactly `size` characters, items, or in value.
  static Rule size(long size) {
    return SizeRules.size(size);
  }

  /// [#size(long)] with a fractional size.
  static Rule size(double size) {
    return SizeRules.size(size);
  }

  // ---- Text and choices -------------------------------------------------------------------

  /// One of the values (for a list, every item is).
  static Rule in(String... values) {
    return TextRules.in("in", values.clone(), false);
  }

  /// One of the values, compared by their `toString()` (an enum's name).
  static Rule in(Collection<?> values) {
    return TextRules.in("in", strings(values), false);
  }

  /// None of the values.
  static Rule notIn(String... values) {
    return TextRules.in("notIn", values.clone(), true);
  }

  /// None of the values, compared by their `toString()` (an enum's name).
  static Rule notIn(Collection<?> values) {
    return TextRules.in("notIn", strings(values), true);
  }

  /// Equal to `<field>_confirmation` in the input (`password` and `password_confirmation`).
  static Rule confirmed() {
    return TextRules.CONFIRMED;
  }

  /// Equal to another field.
  static Rule same(String field) {
    return TextRules.same(field);
  }

  /// Not equal to another field.
  static Rule different(String field) {
    return TextRules.different(field);
  }

  /// Letters only (Unicode letters and marks).
  static Rule alpha() {
    return TextRules.ALPHA;
  }

  /// Letters and numbers only.
  static Rule alphaNum() {
    return TextRules.ALPHA_NUM;
  }

  /// Letters, numbers, `-` and `_` only.
  static Rule alphaDash() {
    return TextRules.ALPHA_DASH;
  }

  /// 7-bit ASCII only.
  static Rule ascii() {
    return TextRules.ASCII;
  }

  /// No upper-case letters.
  static Rule lowercase() {
    return TextRules.LOWERCASE;
  }

  /// No lower-case letters.
  static Rule uppercase() {
    return TextRules.UPPERCASE;
  }

  /// Starts with one of the values.
  static Rule startsWith(String... values) {
    return TextRules.affix("startsWith", values.clone(), true, false,
        "The :attribute field must start with one of the following: :values.");
  }

  /// Ends with one of the values.
  static Rule endsWith(String... values) {
    return TextRules.affix("endsWith", values.clone(), false, false,
        "The :attribute field must end with one of the following: :values.");
  }

  /// Starts with none of the values.
  static Rule doesntStartWith(String... values) {
    return TextRules.affix("doesntStartWith", values.clone(), true, true,
        "The :attribute field must not start with one of the following: :values.");
  }

  /// Ends with none of the values.
  static Rule doesntEndWith(String... values) {
    return TextRules.affix("doesntEndWith", values.clone(), false, true,
        "The :attribute field must not end with one of the following: :values.");
  }

  /// Exactly `digits` digits (0-9 only).
  static Rule digits(int digits) {
    return SizeRules.digits(digits);
  }

  /// Between `min` and `max` digits (0-9 only).
  static Rule digitsBetween(int min, int max) {
    return SizeRules.digitsBetween(min, max);
  }

  // ---- Numbers ----------------------------------------------------------------------------

  /// Greater than another field of the same kind (or than a number, when `field` is one).
  static Rule gt(String field) {
    return SizeRules.gt(field);
  }

  /// Greater than or equal to another field (or a number).
  static Rule gte(String field) {
    return SizeRules.gte(field);
  }

  /// Less than another field (or a number).
  static Rule lt(String field) {
    return SizeRules.lt(field);
  }

  /// Less than or equal to another field (or a number).
  static Rule lte(String field) {
    return SizeRules.lte(field);
  }

  /// A number that is a multiple of `n`.
  static Rule multipleOf(long n) {
    return SizeRules.multipleOf(BigDecimal.valueOf(n), Long.toString(n));
  }

  /// A number that is a multiple of a fraction, compared exactly.
  static Rule multipleOf(double n) {
    return SizeRules.multipleOf(BigDecimal.valueOf(n), Messages.number(n));
  }

  /// A number with exactly `places` decimal places.
  static Rule decimal(int places) {
    return SizeRules.decimal(places, places, Integer.toString(places));
  }

  /// A number with `min` to `max` decimal places.
  static Rule decimal(int min, int max) {
    return SizeRules.decimal(min, max, min + "-" + max);
  }

  // ---- Dates ------------------------------------------------------------------------------

  /// A date after a date (`2026-12-11`), a word (`today`, `tomorrow`, `yesterday`, `now`), or
  /// another field.
  static Rule after(String dateOrField) {
    return DateRules.compare("after", dateOrField, 1, false,
        "The :attribute field must be a date after :date.");
  }

  /// The same date as, or after, a date, a word or another field.
  static Rule afterOrEqual(String dateOrField) {
    return DateRules.compare("afterOrEqual", dateOrField, 1, true,
        "The :attribute field must be a date after or equal to :date.");
  }

  /// A date before a date, a word or another field.
  static Rule before(String dateOrField) {
    return DateRules.compare("before", dateOrField, -1, false,
        "The :attribute field must be a date before :date.");
  }

  /// The same date as, or before, a date, a word or another field.
  static Rule beforeOrEqual(String dateOrField) {
    return DateRules.compare("beforeOrEqual", dateOrField, -1, true,
        "The :attribute field must be a date before or equal to :date.");
  }

  /// After the start of today (UTC, from the application's clock).
  static Rule afterToday() {
    return after("today");
  }

  /// The start of today or later.
  static Rule todayOrAfter() {
    return afterOrEqual("today");
  }

  /// Before the start of today.
  static Rule beforeToday() {
    return before("today");
  }

  /// The start of today or earlier (a date of today passes).
  static Rule todayOrBefore() {
    return beforeOrEqual("today");
  }

  // ---- Formats ----------------------------------------------------------------------------

  /// An email address (the WHATWG syntax browsers use).
  static Rule email() {
    return FormatRules.EMAIL;
  }

  /// An absolute URL with a scheme and a host.
  static Rule url() {
    return FormatRules.URL;
  }

  /// A UUID in `8-4-4-4-12` form, any version.
  static Rule uuid() {
    return FormatRules.UUID;
  }

  /// An IPv4 or IPv6 address.
  static Rule ip() {
    return FormatRules.IP;
  }

  /// An IPv4 address.
  static Rule ipv4() {
    return FormatRules.IPV4;
  }

  /// An IPv6 address.
  static Rule ipv6() {
    return FormatRules.IPV6;
  }

  /// `#rgb`, `#rgba`, `#rrggbb` or `#rrggbbaa`.
  static Rule hexColor() {
    return FormatRules.HEX_COLOR;
  }

  /// The pattern is found in the text; compiled here, once. Anchor it (`^…$`) to match the
  /// whole text.
  static Rule regex(String pattern) {
    return FormatRules.regex("regex", Pattern.compile(pattern), false);
  }

  /// [#regex(String)] with a compiled pattern: keep it in a `static final` field.
  static Rule regex(Pattern pattern) {
    return FormatRules.regex("regex", pattern, false);
  }

  /// The pattern is not found in the text.
  static Rule notRegex(String pattern) {
    return FormatRules.regex("notRegex", Pattern.compile(pattern), true);
  }

  /// [#notRegex(String)] with a compiled pattern.
  static Rule notRegex(Pattern pattern) {
    return FormatRules.regex("notRegex", pattern, true);
  }

  /// A valid IANA timezone identifier (for example `Europe/London` or `UTC`).
  static Rule timezone() {
    return ExtraFormatRules.TIMEZONE;
  }

  /// A valid JSON string.
  static Rule json() {
    return ExtraFormatRules.JSON;
  }

  /// A valid RFC 4648 base64 string.
  static Rule base64() {
    return ExtraFormatRules.BASE64;
  }

  /// A valid 26-character Crockford Base32 ULID.
  static Rule ulid() {
    return ExtraFormatRules.ULID;
  }

  /// A valid MAC address (`AA:BB:CC:DD:EE:FF` or `AA-BB-CC-DD-EE-FF`).
  static Rule macAddress() {
    return ExtraFormatRules.MAC_ADDRESS;
  }

  /// Matches the given [java.time.format.DateTimeFormatter] pattern.
  static Rule dateFormat(String pattern) {
    return ExtraFormatRules.dateFormat(pattern);
  }

  /// An absolute URL whose scheme is one of `schemes` (for example `"https"`).
  static Rule urlSchemes(String... schemes) {
    return ExtraFormatRules.urlSchemes(schemes);
  }

  /// An integer value with at least `min` digits.
  static Rule minDigits(int min) {
    return ExtraFormatRules.minDigits(min);
  }

  /// An integer value with at most `max` digits.
  static Rule maxDigits(int max) {
    return ExtraFormatRules.maxDigits(max);
  }

  /// An object containing every key in `keys`.
  static Rule requiredKeys(String... keys) {
    return ExtraFormatRules.requiredKeys(keys);
  }

  /// An object containing only keys listed in `keys`.
  static Rule allowedKeys(String... keys) {
    return ExtraFormatRules.allowedKeys(keys);
  }

  private static String[] strings(Collection<?> values) {
    String[] out = new String[values.size()];
    int i = 0;
    for (Object v : values) {
      out[i++] = v instanceof Enum<?> e ? e.name() : String.valueOf(v);
    }
    return out;
  }
}
