package io.belac.larajava.validation;

import static io.belac.larajava.validation.Rule.between;
import static io.belac.larajava.validation.Rule.decimal;
import static io.belac.larajava.validation.Rule.digits;
import static io.belac.larajava.validation.Rule.digitsBetween;
import static io.belac.larajava.validation.Rule.field;
import static io.belac.larajava.validation.Rule.gt;
import static io.belac.larajava.validation.Rule.gte;
import static io.belac.larajava.validation.Rule.lt;
import static io.belac.larajava.validation.Rule.lte;
import static io.belac.larajava.validation.Rule.max;
import static io.belac.larajava.validation.Rule.min;
import static io.belac.larajava.validation.Rule.multipleOf;
import static io.belac.larajava.validation.Rule.size;
import static io.belac.larajava.validation.RuleProbe.messages;
import static io.belac.larajava.validation.RuleProbe.one;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/// Sizes are characters for strings, the value for numbers and the count for lists, each with
/// its own message.
class SizeRulesTest {

  private static List<String> name(Object value, Rule... rules) {
    return messages(one(Probe_.NAME, value), field(Probe_.NAME, rules));
  }

  private static List<String> count(Object value, Rule... rules) {
    return messages(one(Probe_.COUNT, value), field(Probe_.COUNT, rules));
  }

  private static List<String> tags(List<String> value, Rule... rules) {
    return messages(one(Probe_.TAGS, value), field(Probe_.TAGS, rules));
  }

  @Test
  void minTakesTheWordingOfTheFieldsType() {
    assertThat(name("abc", min(3))).isEmpty();
    assertThat(name("ab", min(3)))
        .containsExactly("The name field must be at least 3 characters.");
    assertThat(count(3, min(3))).isEmpty();
    assertThat(count("2", min(3))).containsExactly("The count field must be at least 3.");
    assertThat(tags(List.of("a"), min(2)))
        .containsExactly("The tags field must have at least 2 items.");
    assertThat(messages(one(Probe_.AMOUNT, 2.4), field(Probe_.AMOUNT, min(2.5))))
        .containsExactly("The amount field must be at least 2.5.");
  }

  @Test
  void maxCountsCharactersNotBytes() {
    assertThat(name("ééé", max(3))).isEmpty();
    assertThat(name("abcd", max(3)))
        .containsExactly("The name field must not be greater than 3 characters.");
    assertThat(count(4, max(3))).containsExactly("The count field must not be greater than 3.");
    assertThat(tags(List.of("a", "b"), max(1)))
        .containsExactly("The tags field must not have more than 1 items.");
  }

  @Test
  void betweenIsInclusive() {
    assertThat(name("abc", between(2, 4))).isEmpty();
    assertThat(name("a", between(2, 4)))
        .containsExactly("The name field must be between 2 and 4 characters.");
    assertThat(count(5, between(2, 4)))
        .containsExactly("The count field must be between 2 and 4.");
    assertThat(tags(List.of(), between(1, 2)))
        .containsExactly("The tags field must have between 1 and 2 items.");
  }

  @Test
  void sizeIsExact() {
    assertThat(name("abc", size(3))).isEmpty();
    assertThat(name("ab", size(3))).containsExactly("The name field must be 3 characters.");
    assertThat(count(2, size(3))).containsExactly("The count field must be 3.");
    assertThat(tags(List.of("a"), size(2)))
        .containsExactly("The tags field must contain 2 items.");
  }

  @Test
  void comparesWithAnotherField() {
    Map<String, ?> input = Map.of(Probe_.LOW, 5, Probe_.HIGH, 3);
    assertThat(messages(input, field(Probe_.HIGH, gt(Probe_.LOW))))
        .containsExactly("The high field must be greater than 5.");
    assertThat(messages(input, field(Probe_.HIGH, gte(Probe_.LOW))))
        .containsExactly("The high field must be greater than or equal to 5.");
    assertThat(messages(input, field(Probe_.LOW, lt(Probe_.HIGH))))
        .containsExactly("The low field must be less than 3.");
    assertThat(messages(input, field(Probe_.LOW, lte(Probe_.HIGH))))
        .containsExactly("The low field must be less than or equal to 3.");
    assertThat(messages(input, field(Probe_.LOW, gt(Probe_.HIGH)), field(Probe_.HIGH,
        lte(Probe_.LOW)))).isEmpty();
    assertThat(messages(Map.of(Probe_.LOW, 3, Probe_.HIGH, 3), field(Probe_.HIGH,
        gte(Probe_.LOW), lte(Probe_.LOW)))).isEmpty();
  }

  @Test
  void comparesStringsAndListsBySize() {
    assertThat(messages(Map.of(Probe_.NAME, "ab", Probe_.PASSWORD, "abc"),
        field(Probe_.NAME, gt(Probe_.PASSWORD))))
        .containsExactly("The name field must be greater than 3 characters.");
    assertThat(messages(Map.of(Probe_.TAGS, List.of("a"), Probe_.SCORES, List.of(1, 2)),
        field(Probe_.TAGS, gte(Probe_.SCORES))))
        .containsExactly("The tags field must have 2 items or more.");
    assertThat(messages(Map.of(Probe_.TAGS, List.of("a", "b"), Probe_.SCORES, List.of(1)),
        field(Probe_.TAGS, lt(Probe_.SCORES))))
        .containsExactly("The tags field must have less than 1 items.");
  }

  @Test
  void comparesWithANumberWhenNoSuchFieldWasSent() {
    assertThat(count(10, gt("9"))).isEmpty();
    assertThat(count(9, gt("9"))).containsExactly("The count field must be greater than 9.");
  }

  @Test
  void aMissingOtherFieldFails() {
    assertThat(count(1, lt(Probe_.HIGH))).containsExactly("The count field must be less than high.");
  }

  @Test
  void digitsCountsDigitsOnly() {
    assertThat(name("0123", digits(4))).isEmpty();
    assertThat(name("12a4", digits(4))).containsExactly("The name field must be 4 digits.");
    assertThat(name("123", digits(4))).containsExactly("The name field must be 4 digits.");
    assertThat(name("123", digitsBetween(2, 4))).isEmpty();
    assertThat(name("12345", digitsBetween(2, 4)))
        .containsExactly("The name field must be between 2 and 4 digits.");
  }

  @Test
  void multipleOfWorksForFractions() {
    assertThat(count(15, multipleOf(5))).isEmpty();
    assertThat(count(16, multipleOf(5)))
        .containsExactly("The count field must be a multiple of 5.");
    assertThat(messages(one(Probe_.AMOUNT, 0.75), field(Probe_.AMOUNT, multipleOf(0.25))))
        .isEmpty();
    assertThat(messages(one(Probe_.AMOUNT, 0.8), field(Probe_.AMOUNT, multipleOf(0.25))))
        .containsExactly("The amount field must be a multiple of 0.25.");
  }

  @Test
  void decimalPlaces() {
    assertThat(messages(one(Probe_.AMOUNT, "1.50"), field(Probe_.AMOUNT, decimal(2))))
        .isEmpty();
    assertThat(messages(one(Probe_.AMOUNT, "1.5"), field(Probe_.AMOUNT, decimal(2))))
        .containsExactly("The amount field must have 2 decimal places.");
    assertThat(messages(one(Probe_.AMOUNT, "1.5"), field(Probe_.AMOUNT, decimal(1, 3))))
        .isEmpty();
    assertThat(messages(one(Probe_.AMOUNT, "1"), field(Probe_.AMOUNT, decimal(1, 3))))
        .containsExactly("The amount field must have 1-3 decimal places.");
  }

  @Test
  void minAndMaxTogether() {
    assertThat(name("abcdef", min(2), max(5)))
        .containsExactly("The name field must not be greater than 5 characters.");
  }
}
