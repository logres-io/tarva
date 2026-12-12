package io.belac.larajava.schedule;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import org.junit.jupiter.api.Test;

class CronExpressionTest {

  @Test
  void parsesAndMatchesStandardFieldsStepsRangesNamesAndMacros() {
    CronExpression every5 = CronExpression.parse("*/5 * * * *");
    assertThat(every5.isDue(utc(2026, 12, 12, 10, 0))).isTrue();
    assertThat(every5.isDue(utc(2026, 12, 12, 10, 15))).isTrue();
    assertThat(every5.isDue(utc(2026, 12, 12, 10, 14))).isFalse();

    CronExpression weekdaysMorning = CronExpression.parse("30 8 * JAN-DEC MON-FRI");
    // 2026-12-14 is Monday; 2026-12-12 is Saturday
    assertThat(weekdaysMorning.isDue(utc(2026, 12, 14, 8, 30))).isTrue();
    assertThat(weekdaysMorning.isDue(utc(2026, 12, 12, 8, 30))).isFalse();

    CronExpression friThroughSun = CronExpression.parse("0 9 * * FRI-SUN");
    // 2026-12-11 Fri, 2026-12-12 Sat, 2026-12-13 Sun, 2026-12-14 Mon
    assertThat(friThroughSun.isDue(utc(2026, 12, 11, 9, 0))).isTrue();
    assertThat(friThroughSun.isDue(utc(2026, 12, 12, 9, 0))).isTrue();
    assertThat(friThroughSun.isDue(utc(2026, 12, 13, 9, 0))).isTrue();
    assertThat(friThroughSun.isDue(utc(2026, 12, 14, 9, 0))).isFalse();

    // Sunday as 0 and as 7
    assertThat(CronExpression.parse("0 0 * * 7").isDue(utc(2026, 12, 13, 0, 0))).isTrue();
    assertThat(CronExpression.parse("0 0 * * 0").isDue(utc(2026, 12, 13, 0, 0))).isTrue();

    // Macros
    assertThat(CronExpression.parse("@daily").expression()).isEqualTo("0 0 * * *");
    assertThat(CronExpression.parse("@hourly").expression()).isEqualTo("0 * * * *");
    assertThat(CronExpression.parse("@weekly").expression()).isEqualTo("0 0 * * 0");
    assertThat(CronExpression.parse("@monthly").expression()).isEqualTo("0 0 1 * *");
    assertThat(CronExpression.parse("@yearly").expression()).isEqualTo("0 0 1 1 *");
  }

  @Test
  void appliesStandardCronOrSemanticsWhenBothDomAndDowAreRestricted() {
    // 15th of month OR Monday at 10:00
    CronExpression both = CronExpression.parse("0 10 15 * MON");
    // 2026-12-14 is Monday (not 15th) -> matches via DOW
    assertThat(both.isDue(utc(2026, 12, 14, 10, 0))).isTrue();
    // 2026-12-15 is Tuesday (15th) -> matches via DOM
    assertThat(both.isDue(utc(2026, 12, 15, 10, 0))).isTrue();
    // 2026-12-16 is Wednesday (16th) -> neither matches
    assertThat(both.isDue(utc(2026, 12, 16, 10, 0))).isFalse();
  }

  @Test
  void computesNextRunAfterIncludingLeapYear() {
    CronExpression every15 = CronExpression.parse("*/15 * * * *");
    assertThat(every15.nextRunAfter(utc(2026, 12, 12, 10, 0)))
        .isEqualTo(utc(2026, 12, 12, 10, 15));

    CronExpression leapDay = CronExpression.parse("0 0 29 2 *");
    assertThat(leapDay.nextRunAfter(utc(2026, 12, 12, 10, 0)))
        .isEqualTo(utc(2028, 2, 29, 0, 0));
  }

  @Test
  void rejectsInvalidCronExpressions() {
    assertThatThrownBy(() -> CronExpression.parse(""))
        .isInstanceOf(InvalidCronExpressionException.class);
    assertThatThrownBy(() -> CronExpression.parse("* * *"))
        .isInstanceOf(InvalidCronExpressionException.class);
    assertThatThrownBy(() -> CronExpression.parse("60 * * * *"))
        .isInstanceOf(InvalidCronExpressionException.class);
    assertThatThrownBy(() -> CronExpression.parse("*/0 * * * *"))
        .isInstanceOf(InvalidCronExpressionException.class);
    assertThatThrownBy(() -> CronExpression.parse("10-5 * * * *"))
        .isInstanceOf(InvalidCronExpressionException.class);
    assertThatThrownBy(() -> CronExpression.parse("@unknown"))
        .isInstanceOf(InvalidCronExpressionException.class);
  }

  private static ZonedDateTime utc(int year, int month, int day, int hour, int minute) {
    return ZonedDateTime.of(year, month, day, hour, minute, 0, 0, ZoneOffset.UTC);
  }
}
