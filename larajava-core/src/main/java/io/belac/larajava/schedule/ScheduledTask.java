package io.belac.larajava.schedule;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;

/// A scheduled task registered on [Schedule], providing Laravel-style fluent cadence, filtering,
/// timezone, [io.belac.larajava.cache.CacheLock] overlap prevention, one-server locking,
/// background execution, and lifecycle hooks.
public final class ScheduledTask {

  public static final Duration DEFAULT_OVERLAP_EXPIRES_AFTER = Duration.ofHours(24);

  private String name;
  private String description = "";
  private final ThrowingRunnable action;
  private CronExpression cron = CronExpression.parse("* * * * *");
  private ZoneId timezone;
  private final Set<String> environments = new LinkedHashSet<>();
  private final List<BooleanSupplier> whenFilters = new ArrayList<>();
  private final List<BooleanSupplier> skipFilters = new ArrayList<>();
  private boolean withoutOverlapping;
  private Duration overlapExpiresAfter = DEFAULT_OVERLAP_EXPIRES_AFTER;
  private boolean onOneServer;
  private @Nullable String lockStore;
  private boolean runInBackground;
  private final List<Runnable> beforeHooks = new ArrayList<>();
  private final List<Runnable> afterHooks = new ArrayList<>();
  private final List<Runnable> onSuccessHooks = new ArrayList<>();
  private final List<Consumer<Throwable>> onFailureHooks = new ArrayList<>();

  ScheduledTask(String name, ThrowingRunnable action, ZoneId defaultTimezone) {
    this.name = name;
    this.action = action;
    this.timezone = defaultTimezone;
  }

  public String name() {
    return name;
  }

  public ScheduledTask name(String name) {
    this.name = name;
    return this;
  }

  public String description() {
    return description;
  }

  public ScheduledTask description(String description) {
    this.description = description;
    return this;
  }

  public CronExpression cronExpression() {
    return cron;
  }

  public String expression() {
    return cron.expression();
  }

  public ZoneId timezone() {
    return timezone;
  }

  public boolean isWithoutOverlapping() {
    return withoutOverlapping;
  }

  public Duration overlapExpiresAfter() {
    return overlapExpiresAfter;
  }

  public boolean isOnOneServer() {
    return onOneServer;
  }

  public @Nullable String lockStore() {
    return lockStore;
  }

  public boolean isRunInBackground() {
    return runInBackground;
  }

  // ---- Cadence helpers -------------------------------------------------------------------

  public ScheduledTask cron(String expression) {
    this.cron = CronExpression.parse(expression);
    return this;
  }

  public ScheduledTask everyMinute() {
    return cron("* * * * *");
  }

  public ScheduledTask everyTwoMinutes() {
    return cron("*/2 * * * *");
  }

  public ScheduledTask everyThreeMinutes() {
    return cron("*/3 * * * *");
  }

  public ScheduledTask everyFourMinutes() {
    return cron("*/4 * * * *");
  }

  public ScheduledTask everyFiveMinutes() {
    return cron("*/5 * * * *");
  }

  public ScheduledTask everyTenMinutes() {
    return cron("*/10 * * * *");
  }

  public ScheduledTask everyFifteenMinutes() {
    return cron("*/15 * * * *");
  }

  public ScheduledTask everyThirtyMinutes() {
    return cron("0,30 * * * *");
  }

  public ScheduledTask hourly() {
    return cron("0 * * * *");
  }

  public ScheduledTask hourlyAt(int minute) {
    checkRange(minute, 0, 59, "minute");
    return cron(minute + " * * * *");
  }

  public ScheduledTask everyTwoHours() {
    return cron("0 */2 * * *");
  }

  public ScheduledTask everyThreeHours() {
    return cron("0 */3 * * *");
  }

  public ScheduledTask everyFourHours() {
    return cron("0 */4 * * *");
  }

  public ScheduledTask everySixHours() {
    return cron("0 */6 * * *");
  }

  public ScheduledTask daily() {
    return cron("0 0 * * *");
  }

  public ScheduledTask dailyAt(int hour, int minute) {
    checkRange(hour, 0, 23, "hour");
    checkRange(minute, 0, 59, "minute");
    return cron(minute + " " + hour + " * * *");
  }

  /// Schedules daily at `"HH:mm"` (for example `"13:30"`).
  public ScheduledTask dailyAt(String hhMm) {
    LocalTime t = LocalTime.parse(hhMm);
    return dailyAt(t.getHour(), t.getMinute());
  }

  public ScheduledTask twiceDaily(int firstHour, int secondHour) {
    checkRange(firstHour, 0, 23, "firstHour");
    checkRange(secondHour, 0, 23, "secondHour");
    return cron("0 " + firstHour + "," + secondHour + " * * *");
  }

  public ScheduledTask weekly() {
    return cron("0 0 * * 0");
  }

  public ScheduledTask weeklyOn(DayOfWeek day, int hour, int minute) {
    checkRange(hour, 0, 23, "hour");
    checkRange(minute, 0, 59, "minute");
    int dow = day.getValue() % 7;
    return cron(minute + " " + hour + " * * " + dow);
  }

  public ScheduledTask monthly() {
    return cron("0 0 1 * *");
  }

  public ScheduledTask monthlyOn(int dayOfMonth, int hour, int minute) {
    checkRange(dayOfMonth, 1, 31, "dayOfMonth");
    checkRange(hour, 0, 23, "hour");
    checkRange(minute, 0, 59, "minute");
    return cron(minute + " " + hour + " " + dayOfMonth + " * *");
  }

  public ScheduledTask quarterly() {
    return cron("0 0 1 1-12/3 *");
  }

  public ScheduledTask yearly() {
    return cron("0 0 1 1 *");
  }

  // ---- Day-of-week constraints -----------------------------------------------------------

  public ScheduledTask weekdays() {
    this.cron = cron.withField(4, "1-5");
    return this;
  }

  public ScheduledTask weekends() {
    this.cron = cron.withField(4, "6,0");
    return this;
  }

  public ScheduledTask sundays() {
    return days(DayOfWeek.SUNDAY);
  }

  public ScheduledTask mondays() {
    return days(DayOfWeek.MONDAY);
  }

  public ScheduledTask tuesdays() {
    return days(DayOfWeek.TUESDAY);
  }

  public ScheduledTask wednesdays() {
    return days(DayOfWeek.WEDNESDAY);
  }

  public ScheduledTask thursdays() {
    return days(DayOfWeek.THURSDAY);
  }

  public ScheduledTask fridays() {
    return days(DayOfWeek.FRIDAY);
  }

  public ScheduledTask saturdays() {
    return days(DayOfWeek.SATURDAY);
  }

  public ScheduledTask days(DayOfWeek... days) {
    if (days.length == 0) {
      throw new IllegalArgumentException("at least one DayOfWeek is required");
    }
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < days.length; i++) {
      if (i > 0) {
        sb.append(',');
      }
      sb.append(days[i].getValue() % 7);
    }
    this.cron = cron.withField(4, sb.toString());
    return this;
  }

  // ---- Filters, timezone, locking, hooks -------------------------------------------------

  public ScheduledTask timezone(ZoneId zone) {
    this.timezone = zone;
    return this;
  }

  public ScheduledTask timezone(String zoneId) {
    return timezone(ZoneId.of(zoneId));
  }

  public ScheduledTask environments(String... envs) {
    for (String env : envs) {
      environments.add(env);
    }
    return this;
  }

  public ScheduledTask when(BooleanSupplier condition) {
    whenFilters.add(condition);
    return this;
  }

  public ScheduledTask skip(BooleanSupplier condition) {
    skipFilters.add(condition);
    return this;
  }

  public ScheduledTask between(LocalTime start, LocalTime end) {
    return when(() -> isWithin(currentLocalTime(), start, end));
  }

  public ScheduledTask unlessBetween(LocalTime start, LocalTime end) {
    return skip(() -> isWithin(currentLocalTime(), start, end));
  }

  /// Prevents concurrent executions using a [io.belac.larajava.cache.CacheLock] with a 24h TTL.
  public ScheduledTask withoutOverlapping() {
    return withoutOverlapping(DEFAULT_OVERLAP_EXPIRES_AFTER);
  }

  /// Prevents concurrent executions using a [io.belac.larajava.cache.CacheLock] with `expiresAfter` TTL.
  public ScheduledTask withoutOverlapping(Duration expiresAfter) {
    if (expiresAfter.isZero() || expiresAfter.isNegative()) {
      throw new IllegalArgumentException("overlap lock TTL must be positive");
    }
    this.withoutOverlapping = true;
    this.overlapExpiresAfter = expiresAfter;
    return this;
  }

  /// Ensures only a single server executes each due minute via a per-minute [io.belac.larajava.cache.CacheLock].
  public ScheduledTask onOneServer() {
    this.onOneServer = true;
    return this;
  }

  /// Selects a specific named cache store for `withoutOverlapping` and `onOneServer` locks.
  public ScheduledTask lockStore(String cacheStoreName) {
    this.lockStore = cacheStoreName;
    return this;
  }

  /// Executes this task asynchronously on a virtual thread when due.
  public ScheduledTask runInBackground() {
    this.runInBackground = true;
    return this;
  }

  public ScheduledTask before(Runnable hook) {
    beforeHooks.add(hook);
    return this;
  }

  public ScheduledTask after(Runnable hook) {
    afterHooks.add(hook);
    return this;
  }

  public ScheduledTask onSuccess(Runnable hook) {
    onSuccessHooks.add(hook);
    return this;
  }

  public ScheduledTask onFailure(Consumer<Throwable> hook) {
    onFailureHooks.add(hook);
    return this;
  }

  // ---- Evaluation helpers ----------------------------------------------------------------

  /// Returns `true` if the cron expression matches `now` in this task's timezone.
  public boolean isDue(Instant now) {
    return cron.isDue(now.atZone(timezone));
  }

  /// Computes the next due instant after `from` in this task's timezone.
  public ZonedDateTime nextRunAfter(Instant from) {
    return cron.nextRunAfter(from.atZone(timezone));
  }

  /// Stable mutex key derived from task name and cron expression.
  public String mutexKey() {
    try {
      MessageDigest md = MessageDigest.getInstance("SHA-256");
      byte[] digest = md.digest((name + "\0" + cron.expression()).getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(digest, 0, 16);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  boolean passesFilters(Instant now, String environment) {
    if (!environments.isEmpty() && !environments.contains(environment)) {
      return false;
    }
    return ScopedValue.where(ScheduleEvalTime.CURRENT, now.atZone(timezone).toLocalTime())
        .call(this::evaluatePredicates);
  }

  private boolean evaluatePredicates() {
    for (BooleanSupplier condition : whenFilters) {
      if (!condition.getAsBoolean()) {
        return false;
      }
    }
    for (BooleanSupplier condition : skipFilters) {
      if (condition.getAsBoolean()) {
        return false;
      }
    }
    return true;
  }

  ThrowingRunnable action() {
    return action;
  }

  List<Runnable> beforeHooks() {
    return beforeHooks;
  }

  List<Runnable> afterHooks() {
    return afterHooks;
  }

  List<Runnable> onSuccessHooks() {
    return onSuccessHooks;
  }

  List<Consumer<Throwable>> onFailureHooks() {
    return onFailureHooks;
  }

  private static LocalTime currentLocalTime() {
    return ScheduleEvalTime.CURRENT.get();
  }

  private static boolean isWithin(LocalTime time, LocalTime start, LocalTime end) {
    if (!start.isAfter(end)) {
      return !time.isBefore(start) && !time.isAfter(end);
    }
    // Overnight range (e.g., 22:00 to 06:00)
    return !time.isBefore(start) || !time.isAfter(end);
  }

  private static void checkRange(int value, int min, int max, String field) {
    if (value < min || value > max) {
      throw new IllegalArgumentException(
          field + " must be between " + min + " and " + max + ", got " + value);
    }
  }
}
