package io.belac.larajava.support;

import io.belac.larajava.ValueBased;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;

/// Immutable Carbon-inspired date/time helper wrapping [ZonedDateTime]. Always constructed from an
/// injected [InstantSource] (never `Instant.now()`).
@ValueBased
public record Time(ZonedDateTime value) implements Comparable<Time> {

  public static Time now(InstantSource clock) {
    return new Time(clock.instant().atZone(ZoneOffset.UTC));
  }

  public static Time now(InstantSource clock, ZoneId zone) {
    return new Time(clock.instant().atZone(zone));
  }

  public static Time of(Instant instant) {
    return new Time(instant.atZone(ZoneOffset.UTC));
  }

  public static Time of(Instant instant, ZoneId zone) {
    return new Time(instant.atZone(zone));
  }

  public static Time parse(String isoText) {
    if (isoText.endsWith("Z") || isoText.contains("+") || isoText.lastIndexOf('-') > 10) {
      return new Time(ZonedDateTime.parse(isoText));
    }
    return of(Instant.parse(isoText + "Z"));
  }

  public Time inZone(ZoneId zone) {
    return new Time(value.withZoneSameInstant(zone));
  }

  public Time utc() {
    return inZone(ZoneOffset.UTC);
  }

  public Time plusSeconds(long n) { return new Time(value.plusSeconds(n)); }
  public Time plusMinutes(long n) { return new Time(value.plusMinutes(n)); }
  public Time plusHours(long n) { return new Time(value.plusHours(n)); }
  public Time plusDays(long n) { return new Time(value.plusDays(n)); }
  public Time plusWeeks(long n) { return new Time(value.plusWeeks(n)); }
  public Time plusMonths(long n) { return new Time(value.plusMonths(n)); }
  public Time plusYears(long n) { return new Time(value.plusYears(n)); }

  public Time minusSeconds(long n) { return new Time(value.minusSeconds(n)); }
  public Time minusMinutes(long n) { return new Time(value.minusMinutes(n)); }
  public Time minusHours(long n) { return new Time(value.minusHours(n)); }
  public Time minusDays(long n) { return new Time(value.minusDays(n)); }
  public Time minusWeeks(long n) { return new Time(value.minusWeeks(n)); }
  public Time minusMonths(long n) { return new Time(value.minusMonths(n)); }
  public Time minusYears(long n) { return new Time(value.minusYears(n)); }

  public Time startOfDay() {
    return new Time(value.toLocalDate().atStartOfDay(value.getZone()));
  }

  public Time endOfDay() {
    return new Time(value.toLocalDate().atTime(LocalTime.MAX).atZone(value.getZone()));
  }

  public Time startOfWeek() {
    return new Time(value.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        .toLocalDate().atStartOfDay(value.getZone()));
  }

  public Time endOfWeek() {
    return new Time(value.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY))
        .toLocalDate().atTime(LocalTime.MAX).atZone(value.getZone()));
  }

  public Time startOfMonth() {
    return new Time(value.withDayOfMonth(1).toLocalDate().atStartOfDay(value.getZone()));
  }

  public Time endOfMonth() {
    return new Time(value.with(TemporalAdjusters.lastDayOfMonth())
        .toLocalDate().atTime(LocalTime.MAX).atZone(value.getZone()));
  }

  public Time startOfYear() {
    return new Time(value.withDayOfYear(1).toLocalDate().atStartOfDay(value.getZone()));
  }

  public Time endOfYear() {
    return new Time(value.with(TemporalAdjusters.lastDayOfYear())
        .toLocalDate().atTime(LocalTime.MAX).atZone(value.getZone()));
  }

  public boolean isPast(InstantSource clock) {
    return toInstant().isBefore(clock.instant());
  }

  public boolean isFuture(InstantSource clock) {
    return toInstant().isAfter(clock.instant());
  }

  public boolean isToday(InstantSource clock) {
    return value.toLocalDate().equals(clock.instant().atZone(value.getZone()).toLocalDate());
  }

  public boolean isWeekend() {
    DayOfWeek d = value.getDayOfWeek();
    return d == DayOfWeek.SATURDAY || d == DayOfWeek.SUNDAY;
  }

  public boolean isWeekday() {
    return !isWeekend();
  }

  public boolean isBefore(Time other) {
    return toInstant().isBefore(other.toInstant());
  }

  public boolean isAfter(Time other) {
    return toInstant().isAfter(other.toInstant());
  }

  public boolean isBetween(Time start, Time end) {
    Instant i = toInstant();
    return !i.isBefore(start.toInstant()) && !i.isAfter(end.toInstant());
  }

  public long diffInSeconds(Time other) {
    return ChronoUnit.SECONDS.between(toInstant(), other.toInstant());
  }

  public long diffInMinutes(Time other) {
    return ChronoUnit.MINUTES.between(toInstant(), other.toInstant());
  }

  public long diffInHours(Time other) {
    return ChronoUnit.HOURS.between(toInstant(), other.toInstant());
  }

  public long diffInDays(Time other) {
    return ChronoUnit.DAYS.between(toInstant(), other.toInstant());
  }

  /// Human-readable relative duration relative to `clock` (`"5 minutes ago"`, `"in 2 days"`, `"just now"`).
  public String diffForHumans(InstantSource clock) {
    long seconds = Duration.between(clock.instant(), toInstant()).toSeconds();
    long abs = Math.abs(seconds);
    if (abs < 5) {
      return "just now";
    }
    String phrase;
    if (abs < 60) {
      phrase = unit(abs, "second");
    } else if (abs < 3600) {
      phrase = unit(abs / 60, "minute");
    } else if (abs < 86400) {
      phrase = unit(abs / 3600, "hour");
    } else if (abs < 86400 * 30L) {
      phrase = unit(abs / 86400, "day");
    } else if (abs < 86400 * 365L) {
      phrase = unit(abs / (86400 * 30L), "month");
    } else {
      phrase = unit(abs / (86400 * 365L), "year");
    }
    return seconds < 0 ? phrase + " ago" : "in " + phrase;
  }

  private static String unit(long count, String singular) {
    return count == 1 ? "1 " + singular : count + " " + singular + "s";
  }

  public Instant toInstant() {
    return value.toInstant();
  }

  public String toIsoString() {
    return DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(value);
  }

  public String format(String pattern) {
    return DateTimeFormatter.ofPattern(pattern).format(value);
  }

  @Override
  public int compareTo(Time other) {
    return toInstant().compareTo(other.toInstant());
  }
}
