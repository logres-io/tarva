package io.belac.larajava.validation;

import static io.belac.larajava.validation.Rule.accepted;
import static io.belac.larajava.validation.Rule.declined;
import static io.belac.larajava.validation.Rule.field;
import static io.belac.larajava.validation.Rule.filled;
import static io.belac.larajava.validation.Rule.max;
import static io.belac.larajava.validation.Rule.missing;
import static io.belac.larajava.validation.Rule.present;
import static io.belac.larajava.validation.Rule.prohibited;
import static io.belac.larajava.validation.Rule.required;
import static io.belac.larajava.validation.RuleProbe.messages;
import static io.belac.larajava.validation.RuleProbe.one;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/// Absent, null and empty, as each presence rule sees them. An empty string arrives as null.
class PresenceRulesTest {

  private static final Map<String, ?> ABSENT = Map.of();
  private static final Map<String, ?> NULL = one(Probe_.NAME, null);
  private static final Map<String, ?> EMPTY_STRING = one(Probe_.NAME, "   ");
  private static final Map<String, ?> VALUE = one(Probe_.NAME, "Ada");

  @Test
  void requiredFailsWhenAbsentNullOrEmpty() {
    FieldRules rules = field(Probe_.NAME, required());
    String message = "The name field is required.";
    assertThat(messages(ABSENT, rules)).containsExactly(message);
    assertThat(messages(NULL, rules)).containsExactly(message);
    assertThat(messages(EMPTY_STRING, rules)).containsExactly(message);
    assertThat(messages(one(Probe_.TAGS, List.of()), field(Probe_.TAGS, required())))
        .containsExactly("The tags field is required.");
    assertThat(messages(VALUE, rules)).isEmpty();
  }

  @Test
  void filledFailsOnlyWhenPresentAndEmpty() {
    FieldRules rules = field(Probe_.NAME, filled());
    String message = "The name field must have a value.";
    assertThat(messages(ABSENT, rules)).isEmpty();
    assertThat(messages(NULL, rules)).containsExactly(message);
    assertThat(messages(EMPTY_STRING, rules)).containsExactly(message);
    assertThat(messages(VALUE, rules)).isEmpty();
  }

  @Test
  void presentAcceptsNullButNotAbsence() {
    FieldRules rules = field(Probe_.NAME, present());
    assertThat(messages(ABSENT, rules)).containsExactly("The name field must be present.");
    assertThat(messages(NULL, rules)).isEmpty();
    assertThat(messages(EMPTY_STRING, rules)).isEmpty();
    assertThat(messages(VALUE, rules)).isEmpty();
  }

  @Test
  void missingRefusesEvenNull() {
    FieldRules rules = field(Probe_.NAME, missing());
    String message = "The name field must be missing.";
    assertThat(messages(ABSENT, rules)).isEmpty();
    assertThat(messages(NULL, rules)).containsExactly(message);
    assertThat(messages(EMPTY_STRING, rules)).containsExactly(message);
    assertThat(messages(VALUE, rules)).containsExactly(message);
  }

  @Test
  void prohibitedAllowsAbsentNullAndEmpty() {
    FieldRules rules = field(Probe_.NAME, prohibited());
    assertThat(messages(ABSENT, rules)).isEmpty();
    assertThat(messages(NULL, rules)).isEmpty();
    assertThat(messages(EMPTY_STRING, rules)).isEmpty();
    assertThat(messages(VALUE, rules)).containsExactly("The name field is prohibited.");
  }

  @Test
  void acceptedAndDeclinedTakeLaravelsWords() {
    FieldRules accept = field(Probe_.TERMS, accepted());
    for (Object yes : List.of("yes", "on", "1", "true", 1, true)) {
      assertThat(messages(one(Probe_.TERMS, yes), accept)).as("%s", yes).isEmpty();
    }
    assertThat(messages(one(Probe_.TERMS, "no"), accept))
        .containsExactly("The terms field must be accepted.");
    assertThat(messages(ABSENT, accept)).containsExactly("The terms field must be accepted.");

    FieldRules decline = field(Probe_.TERMS, declined());
    for (Object no : List.of("no", "off", "0", "false", 0, false)) {
      assertThat(messages(one(Probe_.TERMS, no), decline)).as("%s", no).isEmpty();
    }
    assertThat(messages(one(Probe_.TERMS, "yes"), decline))
        .containsExactly("The terms field must be declined.");
  }

  @Test
  void otherRulesSkipAbsentAndNullValues() {
    FieldRules rules = field(Probe_.NAME, max(2));
    assertThat(messages(ABSENT, rules)).isEmpty();
    assertThat(messages(NULL, rules)).isEmpty();
    assertThat(messages(VALUE, rules))
        .containsExactly("The name field must not be greater than 2 characters.");
  }

  @Test
  void sometimesSkipsEveryRuleWhenAbsent() {
    FieldRules rules = field(Probe_.NICKNAME, required(), max(2));
    assertThat(messages(ABSENT, rules)).isEmpty();
    assertThat(messages(one(Probe_.NICKNAME, null), rules))
        .containsExactly("The nickname field is required.");
    assertThat(messages(one(Probe_.NICKNAME, "Adalovelace"), rules))
        .containsExactly("The nickname field must not be greater than 2 characters.");
    assertThat(messages(one(Probe_.NICKNAME, "Ad"), rules)).isEmpty();
  }

  @Test
  void aFieldStopsAtItsFirstFailure() {
    assertThat(messages(ABSENT, field(Probe_.NAME, required(), max(2), required())))
        .containsExactly("The name field is required.");
  }
}
