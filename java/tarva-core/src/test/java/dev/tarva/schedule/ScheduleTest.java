package dev.tarva.schedule;

import static org.assertj.core.api.Assertions.assertThat;

import dev.tarva.config.Env;
import dev.tarva.foundation.Application;
import dev.tarva.process.ProcessFake;
import dev.tarva.queue.QueueFake;
import dev.tarva.testing.MutableClock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class ScheduleTest {

  @Test
  void runsDueTasksWithTimezoneFiltersHooksAndFailureIsolation() {
    // 2026-12-14 is Monday; 13:30 UTC == 08:30 America/New_York
    MutableClock clock = new MutableClock(Instant.parse("2026-12-14T13:30:00Z"));
    // Due tasks run concurrently, each on its own virtual thread.
    List<String> trace = Collections.synchronizedList(new ArrayList<>());

    Application app = Application.configure(Env.of(Map.of("APP_ENV", "production")))
        .withClock(clock)
        .withServices(
            Schedule.KEY,
            Schedule.define(s -> {
              s.call("ny-report", () -> trace.add("run:ny-report"))
                  .dailyAt("08:30")
                  .weekdays()
                  .timezone(ZoneId.of("America/New_York"))
                  .environments("production")
                  .between(LocalTime.of(8, 0), LocalTime.of(17, 0))
                  .before(() -> trace.add("before:ny"))
                  .onSuccess(() -> trace.add("success:ny"))
                  .after(() -> trace.add("after:ny"));

              s.call("staging-only", () -> trace.add("run:staging"))
                  .everyMinute()
                  .environments("staging");

              s.call("skipped-flag", () -> trace.add("run:skipped"))
                  .everyMinute()
                  .skip(() -> true);

              s.call("boom", () -> {
                trace.add("run:boom");
                throw new IllegalStateException("task exploded");
              })
                  .everyMinute()
                  .onFailure(e -> trace.add("failure:" + e.getMessage()))
                  .after(() -> trace.add("after:boom"));

              s.call("after-boom", () -> trace.add("run:after-boom"))
                  .everyThirtyMinutes();

              s.call("not-due", () -> trace.add("run:not-due"))
                  .weeklyOn(DayOfWeek.SUNDAY, 0, 0);
            }))
        .build();

    try (app) {
      ScheduleRunResult[] holder = new ScheduleRunResult[1];
      app.run(() -> holder[0] = Schedule.KEY.get().runDue());
      ScheduleRunResult result = holder[0];

      assertThat(result.ranCount()).isEqualTo(2);
      assertThat(result.failedCount()).isEqualTo(1);
      assertThat(result.hasFailures()).isTrue();
      assertThat(result.outcome("ny-report").status()).isEqualTo(ScheduleTaskStatus.RAN);
      assertThat(result.outcome("staging-only").status())
          .isEqualTo(ScheduleTaskStatus.SKIPPED_FILTER);
      assertThat(result.outcome("skipped-flag").status())
          .isEqualTo(ScheduleTaskStatus.SKIPPED_FILTER);
      assertThat(result.outcome("boom").status()).isEqualTo(ScheduleTaskStatus.FAILED);
      assertThat(result.outcome("after-boom").status()).isEqualTo(ScheduleTaskStatus.RAN);
      assertThat(result.outcome("not-due").status())
          .isEqualTo(ScheduleTaskStatus.SKIPPED_NOT_DUE);

      // Hooks keep their order within a task; tasks interleave freely.
      assertThat(trace).containsExactlyInAnyOrder(
          "before:ny",
          "run:ny-report",
          "success:ny",
          "after:ny",
          "run:boom",
          "failure:task exploded",
          "after:boom",
          "run:after-boom");
      assertThat(trace.stream().filter(e -> e.endsWith("ny") || e.endsWith("ny-report")))
          .containsExactly("before:ny", "run:ny-report", "success:ny", "after:ny");
      assertThat(trace.stream().filter(e -> e.endsWith("boom") && !e.contains("after-boom")
              || e.startsWith("failure:")))
          .containsExactly("run:boom", "failure:task exploded", "after:boom");
    }
  }

  @Test
  void preventsOverlappingRunsViaCacheLockAndReleasesOnCompletion() throws Exception {
    MutableClock clock = new MutableClock(Instant.parse("2026-12-12T10:00:00Z"));
    CountDownLatch started = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    AtomicInteger runs = new AtomicInteger();

    Application app = Application.configure(Env.of(Map.of()))
        .withClock(clock)
        .withServices(
            Schedule.KEY,
            Schedule.define(s -> s.call("slow-sync", () -> {
              runs.incrementAndGet();
              started.countDown();
              release.await(5, TimeUnit.SECONDS);
            }).everyMinute().withoutOverlapping(Duration.ofMinutes(5)).runInBackground()))
        .build();

    try (app) {
      ScheduleRunResult[] first = new ScheduleRunResult[1];
      app.run(() -> first[0] = Schedule.KEY.get().runDue());
      assertThat(first[0].outcome("slow-sync").status())
          .isEqualTo(ScheduleTaskStatus.RUNNING_IN_BACKGROUND);
      assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();

      // Second tick while first is still holding the CacheLock -> SKIPPED_OVERLAP
      clock.advance(Duration.ofMinutes(1));
      ScheduleRunResult[] second = new ScheduleRunResult[1];
      app.run(() -> second[0] = Schedule.KEY.get().runDue());
      assertThat(second[0].outcome("slow-sync").status())
          .isEqualTo(ScheduleTaskStatus.SKIPPED_OVERLAP);
      assertThat(runs.get()).isEqualTo(1);

      // Let first run finish -> CacheLock is released -> third tick runs normally!
      release.countDown();
      app.call(() -> {
        Schedule.KEY.get().awaitBackground(Duration.ofSeconds(5));
        return null;
      });

      clock.advance(Duration.ofMinutes(1));
      ScheduleRunResult[] third = new ScheduleRunResult[1];
      app.run(() -> third[0] = Schedule.KEY.get().runDue());
      assertThat(third[0].outcome("slow-sync").status())
          .isEqualTo(ScheduleTaskStatus.RUNNING_IN_BACKGROUND);
      app.call(() -> {
        Schedule.KEY.get().awaitBackground(Duration.ofSeconds(5));
        return null;
      });
      assertThat(runs.get()).isEqualTo(2);
    }
  }

  @Test
  void onOneServerRunsOnlyOncePerMinuteAcrossNodes() {
    MutableClock clock = new MutableClock(Instant.parse("2026-12-12T10:00:05Z"));
    AtomicInteger runs = new AtomicInteger();

    Application app = Application.configure(Env.of(Map.of()))
        .withClock(clock)
        .withServices(
            Schedule.KEY,
            Schedule.define(s -> s.call("billing-sweep", runs::incrementAndGet)
                .everyMinute()
                .onOneServer()))
        .build();

    try (app) {
      ScheduleRunResult[] first = new ScheduleRunResult[1];
      ScheduleRunResult[] peerSameMinute = new ScheduleRunResult[1];
      ScheduleRunResult[] nextMinute = new ScheduleRunResult[1];

      app.run(() -> first[0] = Schedule.KEY.get().runDue());
      assertThat(first[0].outcome("billing-sweep").status()).isEqualTo(ScheduleTaskStatus.RAN);

      // Another server ticks 10 seconds later in the same minute -> skipped
      clock.advance(Duration.ofSeconds(10));
      app.run(() -> peerSameMinute[0] = Schedule.KEY.get().runDue());
      assertThat(peerSameMinute[0].outcome("billing-sweep").status())
          .isEqualTo(ScheduleTaskStatus.SKIPPED_OTHER_SERVER);
      assertThat(runs.get()).isEqualTo(1);

      // Next minute -> allowed to run again
      clock.advance(Duration.ofSeconds(50));
      app.run(() -> nextMinute[0] = Schedule.KEY.get().runDue());
      assertThat(nextMinute[0].outcome("billing-sweep").status()).isEqualTo(ScheduleTaskStatus.RAN);
      assertThat(runs.get()).isEqualTo(2);
    }
  }

  @Test
  void schedulesQueuedJobsAndExternalProcesses() {
    MutableClock clock = new MutableClock(Instant.parse("2026-12-12T08:00:00Z"));

    Application app = Application.configure(Env.of(Map.of()))
        .withClock(clock)
        .withServices(
            Schedule.KEY,
            Schedule.define(s -> {
              s.job("daily-digest", new ScheduledDigestJob("eu")).dailyAt(8, 0);
              s.exec("vacuum", List.of("echo", "ok")).hourly();
            }))
        .build();

    try (app;
        QueueFake queueFake = QueueFake.on(app)) {
      ProcessFake processFake = ProcessFake.on(app);
      processFake.respond("echo*", ProcessFake.result("ok\n"));
      ScheduleRunResult[] holder = new ScheduleRunResult[1];
      app.run(() -> holder[0] = Schedule.KEY.get().runDue());

      assertThat(holder[0].ranCount()).isEqualTo(2);
      assertThat(holder[0].hasFailures()).isFalse();
      queueFake.assertPushed(ScheduledDigestJob.class, j -> j.region().equals("eu"));
      processFake.assertRan("echo ok");
    }
  }

  @Test
  void aScheduledCommandCanHaveItsOwnTimeout() {
    try (Application app =
        Application.configure(Env.of(Map.of()))
            .withServices(
                Schedule.KEY,
                Schedule.define(
                    s ->
                        s.exec(
                                "slow",
                                List.of("sleep", "5"),
                                process -> process.timeout(Duration.ofMillis(50)))
                            .everyMinute()))
            .build()) {
      app.run(() -> assertThat(Schedule.KEY.get().runDue().hasFailures()).isTrue());
    }
  }
}
