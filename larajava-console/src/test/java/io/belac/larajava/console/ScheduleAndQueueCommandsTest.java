package io.belac.larajava.console;

import static org.assertj.core.api.Assertions.assertThat;

import io.belac.larajava.config.Env;
import io.belac.larajava.foundation.Application;
import io.belac.larajava.queue.Queue;
import io.belac.larajava.queue.QueueManager;
import io.belac.larajava.schedule.Schedule;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class ScheduleAndQueueCommandsTest {

  @Test
  void scheduleRunListAndWorkCommandsExecuteDueTasksAndReportStatus() {
    AtomicInteger ran = new AtomicInteger();
    AtomicBoolean shouldFail = new AtomicBoolean();
    InstantSource clock = InstantSource.fixed(Instant.parse("2026-12-12T08:00:00Z"));

    Application app = Application.configure(Env.of(Map.of()))
        .withClock(clock)
        .withServices(
            Schedule.KEY,
            Schedule.define(s -> {
              s.call("cleanup", () -> {
                ran.incrementAndGet();
                if (shouldFail.get()) {
                  throw new IllegalStateException("cleanup error");
                }
              }).hourly().withoutOverlapping();
              s.call("nightly", () -> {}).dailyAt(23, 0).onOneServer();
            }))
        .build();

    try (app) {
      // schedule:list prints cron, name, next due, and options
      StringWriter listOut = new StringWriter();
      int listCode = Console.of(app).out(new PrintWriter(listOut)).run("schedule:list");
      assertThat(listCode).isZero();
      assertThat(listOut.toString())
          .contains("0 * * * *")
          .contains("cleanup")
          .contains("withoutOverlapping")
          .contains("nightly")
          .contains("onOneServer")
          .contains("Showing [2] scheduled tasks");

      // schedule:run runs due task and returns 0
      StringWriter runOut = new StringWriter();
      int runCode = Console.of(app).out(new PrintWriter(runOut)).run("schedule:run");
      assertThat(runCode).isZero();
      assertThat(ran.get()).isEqualTo(1);
      assertThat(runOut.toString()).contains("cleanup").contains("DONE");

      // schedule:run returns exit code 1 when a task fails
      shouldFail.set(true);
      StringWriter failOut = new StringWriter();
      int failCode = Console.of(app).out(new PrintWriter(failOut)).run("schedule:run");
      assertThat(failCode).isEqualTo(1);
      assertThat(failOut.toString()).contains("cleanup").contains("FAIL").contains("cleanup error");

      // schedule:work --max-ticks=1 runs one tick and exits 0
      shouldFail.set(false);
      StringWriter workOut = new StringWriter();
      int workCode = Console.of(app).out(new PrintWriter(workOut)).run("schedule:work", "--max-ticks=1");
      assertThat(workCode).isZero();
      assertThat(workOut.toString()).contains("ran=1 failed=0");
    }
  }

  @Test
  void scheduleRunReportsWhenNoCommandsAreDue() {
    InstantSource clock = InstantSource.fixed(Instant.parse("2026-12-12T08:15:00Z"));
    Application app = Application.configure(Env.of(Map.of()))
        .withClock(clock)
        .withServices(Schedule.KEY, Schedule.define(s -> s.call("hourly-only", () -> {}).hourly()))
        .build();

    try (app) {
      StringWriter out = new StringWriter();
      int code = Console.of(app).out(new PrintWriter(out)).run("schedule:run");
      assertThat(code).isZero();
      assertThat(out.toString()).contains("No scheduled commands are ready to run.");
    }
  }

  @Test
  void queueWorkFailedRetryAndFlushCommandsWorkEndToEnd() {
    List<String> handled = new ArrayList<>();
    AtomicBoolean failFirst = new AtomicBoolean(true);

    Application app = Application.configure(Env.of(Map.of("QUEUE_CONNECTION", "memory")))
        .withServices(
            QueueManager.KEY,
            QueueManager.builder()
                .job(ConsolePingJob.class, job -> job
                    .name("console.ping")
                    .tries(1)
                    .handle(p -> {
                      if (failFirst.get()) {
                        throw new IllegalStateException("offline");
                      }
                      handled.add(p.label());
                    }))
                .boot())
        .build();

    try (app) {
      app.run(() -> {
        Queue.of(new ConsolePingJob("first")).onQueue("high").dispatch();
        Queue.of(new ConsolePingJob("second")).onQueue("low").dispatch();
      });

      // queue:work --once processes only the high-priority job (which fails)
      int onceCode = Console.of(app).run("queue:work", "--queue=high,low", "--once");
      assertThat(onceCode).isZero();
      app.run(() -> {
        assertThat(Queue.size("high")).isZero();
        assertThat(Queue.size("low")).isEqualTo(1);
      });

      // queue:failed lists the failed job
      StringWriter failedOut = new StringWriter();
      int failedCode = Console.of(app).out(new PrintWriter(failedOut)).run("queue:failed");
      assertThat(failedCode).isZero();
      assertThat(failedOut.toString()).contains("console.ping").contains("memory:high");

      // queue:retry all re-enqueues the failed job
      failFirst.set(false);
      StringWriter retryOut = new StringWriter();
      int retryCode = Console.of(app).out(new PrintWriter(retryOut)).run("queue:retry", "all");
      assertThat(retryCode).isZero();
      assertThat(retryOut.toString()).contains("Pushed [1] failed jobs");

      // queue:work --stop-when-empty drains both jobs in priority order
      int drainCode = Console.of(app).run("queue:work", "--queue=high,low", "--stop-when-empty");
      assertThat(drainCode).isZero();
      assertThat(handled).containsExactly("first", "second");

      // queue:flush reports 0 remaining failed jobs
      StringWriter flushOut = new StringWriter();
      int flushCode = Console.of(app).out(new PrintWriter(flushOut)).run("queue:flush");
      assertThat(flushCode).isZero();
      assertThat(flushOut.toString()).contains("Flushed [0] failed jobs.");
    }
  }
}
