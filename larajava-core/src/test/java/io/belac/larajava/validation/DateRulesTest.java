package io.belac.larajava.validation;

import static io.belac.larajava.validation.Rule.after;
import static io.belac.larajava.validation.Rule.afterOrEqual;
import static io.belac.larajava.validation.Rule.afterToday;
import static io.belac.larajava.validation.Rule.before;
import static io.belac.larajava.validation.Rule.beforeOrEqual;
import static io.belac.larajava.validation.Rule.beforeToday;
import static io.belac.larajava.validation.Rule.field;
import static io.belac.larajava.validation.Rule.todayOrAfter;
import static io.belac.larajava.validation.Rule.todayOrBefore;
import static io.belac.larajava.validation.RuleProbe.messages;
import static io.belac.larajava.validation.RuleProbe.one;
import static org.assertj.core.api.Assertions.assertThat;

import io.belac.larajava.config.Env;
import io.belac.larajava.foundation.Application;
import io.belac.larajava.testing.MutableClock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/// Dates compare with fixed dates, other fields, and today on the application's clock (UTC).
class DateRulesTest {

  private final MutableClock clock = new MutableClock(Instant.parse("2026-12-11T15:00:00Z"));
  private final Application app = Application.configure(Env.of(Map.of())).withClock(clock).build();

  @AfterEach
  void close() {
    app.close();
  }

  private List<String> startsOn(String value, Rule rule) throws Exception {
    return app.call(() -> messages(one(Probe_.STARTS_ON, value), field(Probe_.STARTS_ON, rule)));
  }

  private List<String> at(String value, Rule rule) throws Exception {
    return app.call(() -> messages(one(Probe_.AT, value), field(Probe_.AT, rule)));
  }

  @Test
  void comparesWithAFixedDate() throws Exception {
    assertThat(startsOn("2026-12-12", after("2026-12-11"))).isEmpty();
    assertThat(startsOn("2026-12-11", after("2026-12-11")))
        .containsExactly("The starts on field must be a date after 2026-12-11.");
    assertThat(startsOn("2026-12-11", afterOrEqual("2026-12-11"))).isEmpty();
    assertThat(startsOn("2026-12-10", afterOrEqual("2026-12-11")))
        .containsExactly("The starts on field must be a date after or equal to 2026-12-11.");
    assertThat(startsOn("2026-12-10", before("2026-12-11"))).isEmpty();
    assertThat(startsOn("2026-12-11", before("2026-12-11")))
        .containsExactly("The starts on field must be a date before 2026-12-11.");
    assertThat(startsOn("2026-12-11", beforeOrEqual("2026-12-11"))).isEmpty();
    assertThat(startsOn("2026-12-12", beforeOrEqual("2026-12-11")))
        .containsExactly("The starts on field must be a date before or equal to 2026-12-11.");
  }

  @Test
  void comparesWithAnotherField() throws Exception {
    FieldRules rules = field(Probe_.ENDS_ON, after(Probe_.STARTS_ON));
    assertThat(app.call(() -> messages(
        Map.of(Probe_.STARTS_ON, "2026-12-01", Probe_.ENDS_ON, "2026-12-02"), rules))).isEmpty();
    assertThat(app.call(() -> messages(
        Map.of(Probe_.STARTS_ON, "2026-12-02", Probe_.ENDS_ON, "2026-12-01"), rules)))
        .containsExactly("The ends on field must be a date after starts on.");
    assertThat(app.call(() -> messages(Map.of(Probe_.ENDS_ON, "2026-12-01"), rules)))
        .containsExactly("The ends on field must be a date after starts on.");
  }

  @Test
  void todayComesFromTheApplicationsClock() throws Exception {
    assertThat(startsOn("2026-12-12", afterToday())).isEmpty();
    assertThat(startsOn("2026-12-11", afterToday()))
        .containsExactly("The starts on field must be a date after today.");
    assertThat(startsOn("2026-12-11", todayOrAfter())).isEmpty();
    assertThat(startsOn("2026-12-10", todayOrAfter()))
        .containsExactly("The starts on field must be a date after or equal to today.");
    assertThat(startsOn("2026-12-10", beforeToday())).isEmpty();
    assertThat(startsOn("2026-12-11", beforeToday()))
        .containsExactly("The starts on field must be a date before today.");
    assertThat(startsOn("2026-12-11", todayOrBefore())).isEmpty();
    assertThat(startsOn("2026-12-12", todayOrBefore()))
        .containsExactly("The starts on field must be a date before or equal to today.");

    clock.set(Instant.parse("2026-12-13T00:00:00Z"));
    assertThat(startsOn("2026-12-12", afterToday()))
        .containsExactly("The starts on field must be a date after today.");
  }

  @Test
  void instantsCompareToTheStartOfToday() throws Exception {
    assertThat(at("2026-12-11T00:00:01Z", afterToday())).isEmpty();
    assertThat(at("2026-12-10T23:59:59Z", afterToday()))
        .containsExactly("The at field must be a date after today.");
    assertThat(at("2026-12-11T16:00:00+02:00", before("now"))).isEmpty();
    assertThat(at("2026-12-11T16:00:00Z", before("now")))
        .containsExactly("The at field must be a date before now.");
  }
}
