package dev.tarva.schedule;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.tarva.config.Env;
import dev.tarva.foundation.Application;
import dev.tarva.testing.MutableClock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class ScheduleWorkerTest {

  private static final Duration POLL = Duration.ofMillis(5);

  @Test
  void lockAcrossInstancesRunsEachMinuteOnOneWorkerOnly() throws Exception {
    MutableClock clock = new MutableClock(Instant.parse("2026-12-14T10:00:05Z"));
    AtomicInteger runs = new AtomicInteger();
    Application app = appWith(clock, s -> s.call("sweep", runs::incrementAndGet).everyMinute());

    try (app) {
      // Two workers on one app share its cache, as instances share Redis.
      BlockingQueue<ScheduleRunResult> ticks = new LinkedBlockingQueue<>();
      ScheduleWorker.of(app).lockAcrossInstances().onTick(ticks::add).pollEvery(POLL).start();
      ScheduleWorker.of(app).lockAcrossInstances().onTick(ticks::add).pollEvery(POLL).start();

      List<ScheduleTaskStatus> firstMinute = statuses(ticks, 2, "sweep");
      assertThat(firstMinute)
          .containsExactlyInAnyOrder(ScheduleTaskStatus.RAN, ScheduleTaskStatus.SKIPPED_OTHER_SERVER);
      assertThat(runs.get()).isEqualTo(1);

      clock.advance(Duration.ofMinutes(1));
      List<ScheduleTaskStatus> secondMinute = statuses(ticks, 2, "sweep");
      assertThat(secondMinute)
          .containsExactlyInAnyOrder(ScheduleTaskStatus.RAN, ScheduleTaskStatus.SKIPPED_OTHER_SERVER);
      assertThat(runs.get()).isEqualTo(2);
    }
  }

  @Test
  void withoutTheLockEveryWorkerRunsTheMinute() throws Exception {
    MutableClock clock = new MutableClock(Instant.parse("2026-12-14T10:00:05Z"));
    AtomicInteger runs = new AtomicInteger();
    Application app = appWith(clock, s -> s.call("sweep", runs::incrementAndGet).everyMinute());

    try (app) {
      BlockingQueue<ScheduleRunResult> ticks = new LinkedBlockingQueue<>();
      ScheduleWorker.of(app).onTick(ticks::add).pollEvery(POLL).start();
      ScheduleWorker.of(app).onTick(ticks::add).pollEvery(POLL).start();

      assertThat(statuses(ticks, 2, "sweep"))
          .containsExactly(ScheduleTaskStatus.RAN, ScheduleTaskStatus.RAN);
      assertThat(runs.get()).isEqualTo(2);
    }
  }

  @Test
  void aSlowTaskNeverDelaysTheNextMinute() throws Exception {
    MutableClock clock = new MutableClock(Instant.parse("2026-12-14T10:00:05Z"));
    CountDownLatch release = new CountDownLatch(1);
    CountDownLatch twoRunning = new CountDownLatch(2);
    Application app = appWith(clock, s -> s.call("slow", () -> {
      twoRunning.countDown();
      release.await(5, TimeUnit.SECONDS);
    }).everyMinute());

    try (app) {
      ScheduleWorker.of(app).pollEvery(POLL).start();
      awaitUntil(() -> twoRunning.getCount() == 1);

      // The first minute is still running; the next one starts beside it.
      clock.advance(Duration.ofMinutes(1));
      assertThat(twoRunning.await(5, TimeUnit.SECONDS)).isTrue();
      release.countDown();
    }
  }

  @Test
  void closingTheAppStopsTheWorkerAndWaitsForTheRunningTick() throws Exception {
    MutableClock clock = new MutableClock(Instant.parse("2026-12-14T10:00:05Z"));
    CountDownLatch started = new CountDownLatch(1);
    AtomicBoolean finished = new AtomicBoolean();
    AtomicInteger runs = new AtomicInteger();
    Application app = appWith(clock, s -> s.call("report", () -> {
      runs.incrementAndGet();
      started.countDown();
      Thread.sleep(200);
      finished.set(true);
    }).everyMinute());

    ScheduleWorker worker = ScheduleWorker.of(app).pollEvery(POLL).start();
    assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
    app.close();

    assertThat(finished).isTrue();
    clock.advance(Duration.ofMinutes(1));
    Thread.sleep(50);
    assertThat(runs.get()).isEqualTo(1);
    worker.close(); // idempotent
  }

  @Test
  void runStopsAfterMaxTicksAndConfigurationIsFixedOnceStarted() {
    MutableClock clock = new MutableClock(Instant.parse("2026-12-14T10:00:05Z"));
    List<ScheduleRunResult> ticks = new ArrayList<>();
    Application app = appWith(clock, s -> s.call("noop", () -> {}).everyMinute());

    try (app) {
      ScheduleWorker worker = ScheduleWorker.of(app).maxTicks(1).onTick(ticks::add).pollEvery(POLL);
      worker.run();
      assertThat(ticks).singleElement().satisfies(r -> assertThat(r.ranCount()).isEqualTo(1));
      assertThatThrownBy(worker::start).isInstanceOf(IllegalStateException.class);
      assertThatThrownBy(worker::lockAcrossInstances).isInstanceOf(IllegalStateException.class);
    }
  }

  private static Application appWith(MutableClock clock, java.util.function.Consumer<Schedule> s) {
    return Application.configure(Env.of(Map.of()))
        .withClock(clock)
        .withServices(Schedule.KEY, Schedule.define(s))
        .build();
  }

  private static List<ScheduleTaskStatus> statuses(
      BlockingQueue<ScheduleRunResult> ticks, int count, String task) throws InterruptedException {
    List<ScheduleTaskStatus> statuses = new ArrayList<>();
    for (int i = 0; i < count; i++) {
      ScheduleRunResult result = ticks.poll(5, TimeUnit.SECONDS);
      assertThat(result).as("tick %d of %d", i + 1, count).isNotNull();
      ScheduleTaskOutcome outcome = result.outcome(task);
      assertThat(outcome).isNotNull();
      statuses.add(outcome.status());
    }
    return statuses;
  }

  private static void awaitUntil(java.util.function.BooleanSupplier condition)
      throws InterruptedException {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
    while (!condition.getAsBoolean()) {
      assertThat(System.nanoTime()).as("condition within 5s").isLessThan(deadline);
      Thread.sleep(5);
    }
  }
}
