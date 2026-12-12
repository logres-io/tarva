package io.belac.larajava.validation;

import static io.belac.larajava.validation.Rule.alpha;
import static io.belac.larajava.validation.Rule.alphaDash;
import static io.belac.larajava.validation.Rule.alphaNum;
import static io.belac.larajava.validation.Rule.ascii;
import static io.belac.larajava.validation.Rule.bail;
import static io.belac.larajava.validation.Rule.confirmed;
import static io.belac.larajava.validation.Rule.custom;
import static io.belac.larajava.validation.Rule.different;
import static io.belac.larajava.validation.Rule.distinct;
import static io.belac.larajava.validation.Rule.doesntEndWith;
import static io.belac.larajava.validation.Rule.doesntStartWith;
import static io.belac.larajava.validation.Rule.each;
import static io.belac.larajava.validation.Rule.endsWith;
import static io.belac.larajava.validation.Rule.field;
import static io.belac.larajava.validation.Rule.in;
import static io.belac.larajava.validation.Rule.lowercase;
import static io.belac.larajava.validation.Rule.max;
import static io.belac.larajava.validation.Rule.min;
import static io.belac.larajava.validation.Rule.notIn;
import static io.belac.larajava.validation.Rule.required;
import static io.belac.larajava.validation.Rule.same;
import static io.belac.larajava.validation.Rule.startsWith;
import static io.belac.larajava.validation.Rule.uppercase;
import static io.belac.larajava.validation.Rule.when;
import static io.belac.larajava.validation.RuleProbe.errors;
import static io.belac.larajava.validation.RuleProbe.messages;
import static io.belac.larajava.validation.RuleProbe.one;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class TextRulesTest {

  private static List<String> name(Object value, Rule... rules) {
    return messages(one(Probe_.NAME, value), field(Probe_.NAME, rules));
  }

  @Test
  void inAndNotIn() {
    assertThat(name("draft", in("draft", "published"))).isEmpty();
    assertThat(name("other", in("draft", "published")))
        .containsExactly("The selected name is invalid.");
    assertThat(name("HAPPY", in(List.of(Mood.HAPPY)))).isEmpty();
    assertThat(name("draft", notIn("draft"))).containsExactly("The selected name is invalid.");
    assertThat(name("other", notIn("draft"))).isEmpty();
    assertThat(messages(one(Probe_.TAGS, List.of("a", "z")), field(Probe_.TAGS, in("a", "b"))))
        .containsExactly("The selected tags is invalid.");
  }

  @Test
  void confirmedReadsTheConfirmationField() {
    FieldRules rules = field(Probe_.PASSWORD, confirmed());
    assertThat(messages(Map.of("password", "secret", "password_confirmation", "secret"), rules))
        .isEmpty();
    assertThat(messages(Map.of("password", "secret", "password_confirmation", "other"), rules))
        .containsExactly("The password field confirmation does not match.");
    assertThat(messages(Map.of("password", "secret"), rules))
        .containsExactly("The password field confirmation does not match.");
  }

  @Test
  void passwordsAreNotTrimmed() {
    assertThat(messages(Map.of("password", " secret ", "password_confirmation", "secret"),
        field(Probe_.PASSWORD, confirmed())))
        .containsExactly("The password field confirmation does not match.");
  }

  @Test
  void sameAndDifferent() {
    Map<String, ?> equal = Map.of(Probe_.NAME, "Ada", Probe_.PASSWORD, "Ada");
    Map<String, ?> unequal = Map.of(Probe_.NAME, "Ada", Probe_.PASSWORD, "Bob");
    assertThat(messages(equal, field(Probe_.NAME, same(Probe_.PASSWORD)))).isEmpty();
    assertThat(messages(unequal, field(Probe_.NAME, same(Probe_.PASSWORD))))
        .containsExactly("The name field must match password.");
    assertThat(messages(unequal, field(Probe_.NAME, different(Probe_.PASSWORD)))).isEmpty();
    assertThat(messages(equal, field(Probe_.NAME, different(Probe_.PASSWORD))))
        .containsExactly("The name field and password must be different.");
    assertThat(messages(Map.of(Probe_.NAME, "Ada", Probe_.STARTS_ON, "2026-01-01"),
        field(Probe_.NAME, same(Probe_.STARTS_ON))))
        .containsExactly("The name field must match starts on.");
  }

  @Test
  void characterClasses() {
    assertThat(name("Zoë", alpha())).isEmpty();
    assertThat(name("Zoë1", alpha())).containsExactly("The name field must only contain letters.");
    assertThat(name("Zoë1", alphaNum())).isEmpty();
    assertThat(name("Zoë-1", alphaNum()))
        .containsExactly("The name field must only contain letters and numbers.");
    assertThat(name("zoë-1_x", alphaDash())).isEmpty();
    assertThat(name("zoë 1", alphaDash())).containsExactly(
        "The name field must only contain letters, numbers, dashes, and underscores.");
    assertThat(name("a-b c!", ascii())).isEmpty();
    assertThat(name("Zoë", ascii())).containsExactly(
        "The name field must only contain single-byte alphanumeric characters and symbols.");
    assertThat(name("ada 1", lowercase())).isEmpty();
    assertThat(name("Ada", lowercase())).containsExactly("The name field must be lowercase.");
    assertThat(name("ADA 1", uppercase())).isEmpty();
    assertThat(name("Ada", uppercase())).containsExactly("The name field must be uppercase.");
  }

  @Test
  void prefixesAndSuffixes() {
    assertThat(name("https://x", startsWith("http://", "https://"))).isEmpty();
    assertThat(name("ftp://x", startsWith("http://", "https://"))).containsExactly(
        "The name field must start with one of the following: http://, https://.");
    assertThat(name("a.png", endsWith(".png", ".jpg"))).isEmpty();
    assertThat(name("a.gif", endsWith(".png", ".jpg"))).containsExactly(
        "The name field must end with one of the following: .png, .jpg.");
    assertThat(name("admin-x", doesntStartWith("admin"))).containsExactly(
        "The name field must not start with one of the following: admin.");
    assertThat(name("x-admin", doesntStartWith("admin"))).isEmpty();
    assertThat(name("x.exe", doesntEndWith(".exe", ".bat"))).containsExactly(
        "The name field must not end with one of the following: .exe, .bat.");
    assertThat(name("x.txt", doesntEndWith(".exe"))).isEmpty();
  }

  @Test
  void customChecksTheText() {
    Rule even = custom("even", s -> s.length() % 2 == 0, "The :attribute field must be even.");
    assertThat(name("ab", even)).isEmpty();
    assertThat(name("abc", even)).containsExactly("The name field must be even.");
    assertThat(even).hasToString("even");
  }

  @Test
  void eachChecksListItemsWithIndexedKeys() {
    Map<String, List<String>> errors = errors(one(Probe_.TAGS, List.of("ok", "too-long", "x")),
        field(Probe_.TAGS, each(max(3), min(2))));
    assertThat(errors).containsExactly(
        Map.entry("tags.1", List.of("The tags.1 field must not be greater than 3 characters.")),
        Map.entry("tags.2", List.of("The tags.2 field must be at least 2 characters.")));
  }

  @Test
  void anItemFailureDoesNotStopTheListsOwnRules() {
    assertThat(errors(one(Probe_.TAGS, List.of("long-tag")),
        field(Probe_.TAGS, each(max(3)), min(2))))
        .containsOnlyKeys("tags", "tags.0");
  }

  @Test
  void distinctInsideEachFlagsEveryDuplicate() {
    assertThat(errors(one(Probe_.TAGS, List.of("a", "b", "a")),
        field(Probe_.TAGS, each(distinct()))))
        .containsExactly(
            Map.entry("tags.0", List.of("The tags.0 field has a duplicate value.")),
            Map.entry("tags.2", List.of("The tags.2 field has a duplicate value.")));
    assertThat(messages(one(Probe_.TAGS, List.of("a", "b")), field(Probe_.TAGS, each(distinct()))))
        .isEmpty();
    assertThat(messages(one(Probe_.TAGS, List.of("a", "a")), field(Probe_.TAGS, distinct())))
        .containsExactly("The tags field has a duplicate value.");
  }

  @Test
  void whenAppliesRulesOnlyWhenTheConditionHolds() {
    assertThat(messages(Map.of(), field(Probe_.NAME, when(true, required()))))
        .containsExactly("The name field is required.");
    assertThat(messages(Map.of(), field(Probe_.NAME, when(false, required())))).isEmpty();
    assertThat(name("abcd", when(true, max(2)), required()))
        .containsExactly("The name field must not be greater than 2 characters.");
  }

  @Test
  void bailChangesNothing() {
    assertThat(name("abcd", bail(), max(2), min(10)))
        .containsExactly("The name field must not be greater than 2 characters.");
  }
}
