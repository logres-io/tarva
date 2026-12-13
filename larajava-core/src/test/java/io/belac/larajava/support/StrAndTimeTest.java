package io.belac.larajava.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.InstantSource;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

final class StrAndTimeTest {

  @Test
  void stringHelpersCoverCaseSlugsLimitsAndMasking() {
    InstantSource clock = InstantSource.fixed(Instant.parse("2026-06-15T14:30:45Z"));
    assertThat(Str.slug("Hello, World! Café & Co.")).isEqualTo("hello-world-cafe-co");
    assertThat(Str.slug("Larajava 2.0", "_")).isEqualTo("larajava_2_0");
    assertThat(Str.camel("hello_world-example")).isEqualTo("helloWorldExample");
    assertThat(Str.studly("hello_world-example")).isEqualTo("HelloWorldExample");
    assertThat(Str.snake("HelloWorldHTTP")).isEqualTo("hello_world_http");
    assertThat(Str.kebab("helloWorld")).isEqualTo("hello-world");
    assertThat(Str.headline("larajava_http_client")).isEqualTo("Larajava Http Client");
    assertThat(Str.title("hello world")).isEqualTo("Hello World");
    assertThat(Str.limit("The quick brown fox", 9)).isEqualTo("The quick...");
    assertThat(Str.words("one two three four", 2)).isEqualTo("one two...");
    assertThat(Str.before("user@example.com", "@")).isEqualTo("user");
    assertThat(Str.after("user@example.com", "@")).isEqualTo("example.com");
    assertThat(Str.between("[hello]", "[", "]")).isEqualTo("hello");
    assertThat(Str.mask("taylor@example.com", '*', 3, 6)).isEqualTo("tay******ample.com");
    assertThat(Str.mask("1234567890", '*', -4)).isEqualTo("123456****");
    assertThat(Str.squish("  hello\t\n  world  ")).isEqualTo("hello world");
    assertThat(Str.isMatch("admin/*", "admin/users")).isTrue();
    assertThat(Str.isMatch("admin/*", "users/1")).isFalse();
    assertThat(Str.isUuid(Str.uuid().toString())).isTrue();
    assertThat(Str.isUuid(Str.orderedUuid(clock).toString())).isTrue();
    assertThat(Str.isUlid(Str.ulid(clock))).isTrue();
    assertThat(Str.isJson("{\"ok\":true}")).isTrue();
    assertThat(Str.isJson("{broken")).isFalse();
    assertThat(Str.random(24)).hasSize(24);
  }

  @Test
  void timeHelpersFormatDiffsAndBoundariesWithInjectedClock() {
    Instant nowInstant = Instant.parse("2026-06-15T14:30:45Z");
    InstantSource clock = InstantSource.fixed(nowInstant);
    Time now = Time.now(clock, ZoneOffset.UTC);

    assertThat(now.minusMinutes(2).diffForHumans(clock)).isEqualTo("2 minutes ago");
    assertThat(now.plusHours(3).diffForHumans(clock)).isEqualTo("in 3 hours");
    assertThat(now.minusDays(1).diffForHumans(clock)).isEqualTo("1 day ago");
    assertThat(now.diffForHumans(clock)).isEqualTo("just now");

    assertThat(now.minusSeconds(1).isPast(clock)).isTrue();
    assertThat(now.plusSeconds(1).isFuture(clock)).isTrue();
    assertThat(Time.of(Instant.parse("2026-06-15T00:05:00Z")).isToday(clock)).isTrue();
    assertThat(now.isWeekday()).isTrue();
    assertThat(now.isWeekend()).isFalse();

    assertThat(now.startOfDay().toInstant())
        .isEqualTo(Instant.parse("2026-06-15T00:00:00Z"));
    assertThat(now.endOfDay().toInstant())
        .isEqualTo(Instant.parse("2026-06-15T23:59:59.999999999Z"));
    assertThat(now.startOfMonth().toInstant())
        .isEqualTo(Instant.parse("2026-06-01T00:00:00Z"));
    assertThat(now.endOfMonth().toInstant())
        .isEqualTo(Instant.parse("2026-06-30T23:59:59.999999999Z"));
    assertThat(now.diffInDays(now.plusDays(5))).isEqualTo(5);
    assertThat(now.format("yyyy-MM-dd")).isEqualTo("2026-06-15");
  }
}
