package dev.tarva.validation;

import dev.tarva.ValueBased;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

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

  // ---- Conditional rule shortcuts (delegating to Rule) ------------------------------------

  public static Rule requiredIf(boolean condition) {
    return Rule.requiredIf(condition);
  }

  public static Rule requiredIf(BooleanSupplier condition) {
    return Rule.requiredIf(condition);
  }

  public static Rule requiredIf(Predicate<RuleContext> condition) {
    return Rule.requiredIf(condition);
  }

  public static Rule requiredIf(String otherField, String... values) {
    return Rule.requiredIf(otherField, values);
  }

  public static Rule requiredUnless(boolean condition) {
    return Rule.requiredUnless(condition);
  }

  public static Rule requiredUnless(BooleanSupplier condition) {
    return Rule.requiredUnless(condition);
  }

  public static Rule requiredUnless(Predicate<RuleContext> condition) {
    return Rule.requiredUnless(condition);
  }

  public static Rule requiredUnless(String otherField, String... values) {
    return Rule.requiredUnless(otherField, values);
  }

  public static Rule prohibitedIf(boolean condition) {
    return Rule.prohibitedIf(condition);
  }

  public static Rule prohibitedIf(BooleanSupplier condition) {
    return Rule.prohibitedIf(condition);
  }

  public static Rule prohibitedIf(Predicate<RuleContext> condition) {
    return Rule.prohibitedIf(condition);
  }

  public static Rule prohibitedIf(String otherField, String... values) {
    return Rule.prohibitedIf(otherField, values);
  }

  public static Rule prohibitedUnless(boolean condition) {
    return Rule.prohibitedUnless(condition);
  }

  public static Rule prohibitedUnless(BooleanSupplier condition) {
    return Rule.prohibitedUnless(condition);
  }

  public static Rule prohibitedUnless(Predicate<RuleContext> condition) {
    return Rule.prohibitedUnless(condition);
  }

  public static Rule prohibitedUnless(String otherField, String... values) {
    return Rule.prohibitedUnless(otherField, values);
  }

  public static Rule acceptedIf(boolean condition) {
    return Rule.acceptedIf(condition);
  }

  public static Rule acceptedIf(BooleanSupplier condition) {
    return Rule.acceptedIf(condition);
  }

  public static Rule acceptedIf(Predicate<RuleContext> condition) {
    return Rule.acceptedIf(condition);
  }

  public static Rule acceptedIf(String otherField, String... values) {
    return Rule.acceptedIf(otherField, values);
  }

  public static Rule declinedIf(boolean condition) {
    return Rule.declinedIf(condition);
  }

  public static Rule declinedIf(BooleanSupplier condition) {
    return Rule.declinedIf(condition);
  }

  public static Rule declinedIf(Predicate<RuleContext> condition) {
    return Rule.declinedIf(condition);
  }

  public static Rule declinedIf(String otherField, String... values) {
    return Rule.declinedIf(otherField, values);
  }

  public static Rule excludeIf(boolean condition) {
    return Rule.excludeIf(condition);
  }

  public static Rule excludeIf(BooleanSupplier condition) {
    return Rule.excludeIf(condition);
  }

  public static Rule excludeIf(Predicate<RuleContext> condition) {
    return Rule.excludeIf(condition);
  }

  public static Rule excludeIf(String otherField, String... values) {
    return Rule.excludeIf(otherField, values);
  }

  public static Rule excludeUnless(boolean condition) {
    return Rule.excludeUnless(condition);
  }

  public static Rule excludeUnless(BooleanSupplier condition) {
    return Rule.excludeUnless(condition);
  }

  public static Rule excludeUnless(Predicate<RuleContext> condition) {
    return Rule.excludeUnless(condition);
  }

  public static Rule excludeUnless(String otherField, String... values) {
    return Rule.excludeUnless(otherField, values);
  }
}
