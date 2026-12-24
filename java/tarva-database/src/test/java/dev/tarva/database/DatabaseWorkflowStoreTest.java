package dev.tarva.database;

import static org.assertj.core.api.Assertions.assertThat;

import dev.tarva.concurrent.Threads;
import dev.tarva.testing.MutableClock;
import dev.tarva.workflow.WorkflowEngine;
import dev.tarva.workflow.WorkflowInstance;
import dev.tarva.workflow.WorkflowStatus;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;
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

  @Test
  void upgradesATableFromAnOlderVersionAndFinishesItsWorkflows(@TempDir Path dir) {
    MutableClock clock = new MutableClock(Instant.parse("2026-12-24T10:00:00Z"));
    try (Threads threads = Threads.create(1);
        Database db =
            Database.open(DatabaseConfig.of("sqlite:" + dir.resolve("wf.db")), threads, clock)) {
      db.unprepared(
          "CREATE TABLE \"workflows\" (id VARCHAR(64) NOT NULL PRIMARY KEY, name VARCHAR(255) NOT NULL, "
              + "status VARCHAR(32) NOT NULL, input_json TEXT NOT NULL, output_json TEXT NULL, error TEXT NULL, "
              + "wake_at VARCHAR(64) NULL, waiting_for_signal VARCHAR(255) NULL, completed_steps TEXT NOT NULL, "
              + "signals TEXT NOT NULL, created_at VARCHAR(64) NOT NULL, updated_at VARCHAR(64) NOT NULL)");
      db.exec(
          "INSERT INTO \"workflows\" VALUES ('wf-1', 'order', 'WAITING', '\"7\"', NULL, NULL, NULL, 'paid', "
              + "'{\"charge\":\"\\\"ch\\\"\"}', '{}', '2026-12-13T10:00:00Z', '2026-12-13T10:00:00Z')");
      WorkflowEngine engine =
          new WorkflowEngine(clock, new DatabaseWorkflowStore(db).ensureTable().ensureTable());
      engine.register(
          "order",
          String.class,
          (ctx, id) ->
              ctx.step("charge", String.class, () -> "again")
                  + ctx.awaitSignal("paid", String.class));

      assertThat(engine.signal("wf-1", "paid", "!").status()).isEqualTo(WorkflowStatus.COMPLETED);
      assertThat(engine.output("wf-1", String.class)).isEqualTo("ch!");
    }
  }

  @Test
  void refusesToOverwriteWhatAnotherServerSaved(@TempDir Path dir) {
    MutableClock clock = new MutableClock(Instant.parse("2026-12-24T10:00:00Z"));
    try (Threads threads = Threads.create(1);
        Database db =
            Database.open(DatabaseConfig.of("sqlite:" + dir.resolve("wf.db")), threads, clock)) {
      DatabaseWorkflowStore store = new DatabaseWorkflowStore(db).ensureTable();
      assertThat(store.save(instance(1, null))).isTrue();
      assertThat(store.save(instance(1, null))).isFalse();
      assertThat(store.save(instance(3, null))).isFalse();
      assertThat(store.save(instance(2, "server"))).isTrue();
      assertThat(store.save(instance(2, null))).isFalse();
      assertThat(store.find("wf-1")).isEqualTo(instance(2, "server"));
      assertThat(store.find("unknown")).isNull();
      assertThat(store.findAbandoned(clock.instant().plusSeconds(59))).isEmpty();
      assertThat(store.findAbandoned(clock.instant().plusSeconds(60))).hasSize(1);
    }
  }

  private static WorkflowInstance instance(long version, @Nullable String runner) {
    Instant now = Instant.parse("2026-12-24T10:00:00Z");
    return new WorkflowInstance(
        "wf-1", "order", WorkflowStatus.RUNNING, "null", null, null, null, null, Map.of(), Map.of(),
        now, now, version, runner, runner == null ? null : now.plusSeconds(60));
  }
}
