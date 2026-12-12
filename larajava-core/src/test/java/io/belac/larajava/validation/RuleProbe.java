package io.belac.larajava.validation;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// Validates input against rules through [Probe], and returns what failed.
final class RuleProbe {

  private RuleProbe() {}

  /// The messages by field; empty when the input is valid.
  static Map<String, List<String>> errors(Map<String, ?> input, FieldRules... rules) {
    try {
      ScopedValue.where(Probe.RULES, Rules.of(rules))
          .call(() -> Validate.input(InputData.of(input), Probe.class));
      return Map.of();
    } catch (ValidationException e) {
      return e.errors().asMap();
    } catch (RuntimeException e) {
      throw e;
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  /// Every message, in order; empty when the input is valid.
  static List<String> messages(Map<String, ?> input, FieldRules... rules) {
    return errors(input, rules).values().stream().flatMap(List::stream).toList();
  }

  /// Input of one field, whose value may be null.
  static Map<String, ?> one(String field, @Nullable Object value) {
    Map<String, @Nullable Object> map = new HashMap<>();
    map.put(field, value);
    return map;
  }
}
