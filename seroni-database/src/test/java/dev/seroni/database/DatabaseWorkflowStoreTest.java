package dev.seroni.database;

import static org.assertj.core.api.Assertions.assertThat;

import dev.seroni.concurrent.Threads;
import dev.seroni.testing.MutableClock;
import dev.seroni.workflow.WorkflowEngine;
import dev.seroni.workflow.WorkflowInstance;
import dev.seroni.workflow.WorkflowStatus;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class DatabaseWorkflowStoreTest {

  @Test
  void persistsAndReplaysWorkflowAcrossEngineRestartsInSqlite(@TempDir Path dir) {
    MutableClock clock = new MutableClock(Instant.parse("2026-12-13T10:00:00Z"));
    AtomicInteger stepOneRuns = new AtomicInteger();

    try (Threads threads = Threads.create(1);
        Database db =
            Database.open(DatabaseConfig.of("sqlite:" + dir.resolve("wf.db")), threads, clock)) {
      DatabaseWorkflowStore store = new DatabaseWorkflowStore(db).ensureTable();

      WorkflowEngine engine1 = new WorkflowEngine(clock, store);
      engine1.register(
          "onboard",
          String.class,
          (ctx, user) -> {
            String token =
                ctx.step(
                    "create-token",
                    String.class,
                    () -> {
                      stepOneRuns.incrementAndGet();
                      return "tok-" + user;
                    });
            ctx.sleep("wait-day", Duration.ofDays(1));
            return token + ":done";
          });

      WorkflowInstance paused = engine1.start("onboard", "alice");
      assertThat(paused.status()).isEqualTo(WorkflowStatus.WAITING);
      assertThat(stepOneRuns.get()).isEqualTo(1);

      // Simulate full app restart with a brand new WorkflowEngine backed by the same SQLite DB
      clock.advance(Duration.ofDays(1));
      WorkflowEngine engine2 = new WorkflowEngine(clock, new DatabaseWorkflowStore(db));
      engine2.register(
          "onboard",
          String.class,
          (ctx, user) -> {
            String token =
                ctx.step(
                    "create-token",
                    String.class,
                    () -> {
                      stepOneRuns.incrementAndGet();
                      return "tok-" + user;
                    });
            ctx.sleep("wait-day", Duration.ofDays(1));
            return token + ":done";
          });

      assertThat(engine2.resumeDueTimers()).isEqualTo(1);
      assertThat(engine2.find(paused.id()).status()).isEqualTo(WorkflowStatus.COMPLETED);
      assertThat(engine2.output(paused.id(), String.class)).isEqualTo("tok-alice:done");
      assertThat(stepOneRuns.get()).isEqualTo(1); // step 1 was persisted and NOT re-run!
    }
  }
}
