package dev.tarva.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import dev.tarva.testing.MutableClock;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/// Two engines over one store stand for two servers over one database.
final class WorkflowConcurrencyTest {

  private final MutableClock clock = new MutableClock(Instant.parse("2026-12-24T10:00:00Z"));
  private final MemoryWorkflowStore store = new MemoryWorkflowStore();
  private final WorkflowEngine a = new WorkflowEngine(clock, store);
  private final WorkflowEngine b = new WorkflowEngine(clock, store);

  private void register(String name, WorkflowHandler<String, String> handler) {
    a.register(name, String.class, handler);
    b.register(name, String.class, handler);
  }

  @Test
  void keepsASignalThatArrivesWhileAnotherServerRunsAStep() throws Exception {
    CountDownLatch inStep = new CountDownLatch(1);
    CountDownLatch signalled = new CountDownLatch(1);
    register("order", (ctx, id) -> {
      ctx.step("prepare", String.class, () -> {
        inStep.countDown();
        await(signalled);
        return "ready";
      });
      return id + ":" + ctx.awaitSignal("paid", String.class);
    });

    CompletableFuture<WorkflowInstance> run =
        CompletableFuture.supplyAsync(() -> a.start("order", "7"));
    await(inStep);
    String id = store.listByStatus(WorkflowStatus.RUNNING).getFirst().id();
    b.signal(id, "paid", "visa");
    signalled.countDown();

    assertThat(run.get(5, TimeUnit.SECONDS).status()).isEqualTo(WorkflowStatus.COMPLETED);
    assertThat(b.output(id, String.class)).isEqualTo("7:visa");
  }

  @Test
  void runsAStepOnceWhenTwoServersWakeTheSameTimer() throws Exception {
    AtomicInteger charges = new AtomicInteger();
    CountDownLatch both = new CountDownLatch(2);
    register("renewal", (ctx, id) -> {
      ctx.sleep("month", Duration.ofDays(30));
      return ctx.step("charge", String.class, () -> {
        charges.incrementAndGet();
        both.countDown();
        both.await(500, TimeUnit.MILLISECONDS);
        return "paid";
      });
    });
    String id = a.start("renewal", "7").id();
    clock.advance(Duration.ofDays(30));
    // Both see the timer as due before either wakes it.
    CyclicBarrier seen = new CyclicBarrier(2);
    WorkflowStore together =
        (WorkflowStore) Proxy.newProxyInstance(
            getClass().getClassLoader(), new Class<?>[] {WorkflowStore.class}, (proxy, method, args) -> {
              Object result = method.invoke(store, args);
              if (method.getName().equals("findDueTimers")) {
                seen.await(5, TimeUnit.SECONDS);
              }
              return result;
            });
    a.useStore(together);
    b.useStore(together);

    CompletableFuture<Integer> one = CompletableFuture.supplyAsync(a::resumeDueTimers);
    CompletableFuture<Integer> two = CompletableFuture.supplyAsync(b::resumeDueTimers);

    assertThat(one.get(5, TimeUnit.SECONDS) + two.get(5, TimeUnit.SECONDS)).isEqualTo(1);
    assertThat(charges).hasValue(1);
    assertThat(a.find(id).status()).isEqualTo(WorkflowStatus.COMPLETED);
  }

  @Test
  void stopsARunThatAnotherServerCancels() throws Exception {
    CountDownLatch inStep = new CountDownLatch(1);
    CountDownLatch cancelled = new CountDownLatch(1);
    AtomicInteger shipped = new AtomicInteger();
    register("order", (ctx, id) -> {
      ctx.step("pack", String.class, () -> {
        inStep.countDown();
        await(cancelled);
        return "packed";
      });
      ctx.step("ship", shipped::incrementAndGet);
      return id;
    });

    CompletableFuture<WorkflowInstance> run =
        CompletableFuture.supplyAsync(() -> a.start("order", "7"));
    await(inStep);
    b.cancel(store.listByStatus(WorkflowStatus.RUNNING).getFirst().id());
    cancelled.countDown();

    assertThat(run.get(5, TimeUnit.SECONDS).status()).isEqualTo(WorkflowStatus.CANCELLED);
    assertThat(shipped).hasValue(0);
  }

  @Test
  void replaysTheSignalItAlreadyReceivedWhenItIsSentAgain() {
    register("order", (ctx, id) -> {
      String choice = ctx.awaitSignal("choice", String.class);
      ctx.sleep("pause", Duration.ofHours(1));
      return choice;
    });
    String id = a.start("order", "7").id();
    a.signal(id, "choice", "tea");
    a.signal(id, "choice", "coffee");
    clock.advance(Duration.ofHours(1));

    assertThat(a.resumeDueTimers()).isEqualTo(1);
    assertThat(a.output(id, String.class)).isEqualTo("tea");
  }

  @Test
  void doesNotRunAStepAgainWhenSavingItsResultFails() {
    AtomicInteger charges = new AtomicInteger();
    AtomicBoolean down = new AtomicBoolean();
    a.useStore(
        (WorkflowStore) Proxy.newProxyInstance(
            getClass().getClassLoader(), new Class<?>[] {WorkflowStore.class}, (proxy, method, args) -> {
              if (method.getName().equals("save") && down.getAndSet(false)) {
                throw new IllegalStateException("database down");
              }
              return method.invoke(store, args);
            }));
    register("order", (ctx, id) ->
        ctx.step("charge", String.class, 3, () -> {
          down.set(true);
          return "paid-" + charges.incrementAndGet();
        }));

    WorkflowInstance failed = a.start("order", "7");
    assertThat(failed.status()).isEqualTo(WorkflowStatus.FAILED);
    assertThat(failed.error()).contains("database down");

    assertThat(a.resume(failed.id()).status()).isEqualTo(WorkflowStatus.COMPLETED);
    assertThat(a.output(failed.id(), String.class)).isEqualTo("paid-1");
    assertThat(charges).hasValue(1);
  }

  @Test
  void anotherServerFinishesARunWhoseServerStopped() {
    register("order", (ctx, id) -> ctx.step("one", String.class, () -> id) + ":done");
    Instant now = clock.instant();
    WorkflowInstance stopped =
        new WorkflowInstance(
            "wf-1", "order", WorkflowStatus.RUNNING, "\"7\"", null, null, null, null, Map.of(),
            Map.of(), now, now, 1, "a server that stopped", now.plusSeconds(60));
    assertThat(store.save(stopped)).isTrue();

    assertThat(b.resumeDueTimers()).isZero();
    assertThat(b.resume("wf-1").status()).isEqualTo(WorkflowStatus.RUNNING);
    clock.advance(Duration.ofSeconds(60));
    assertThat(b.resumeDueTimers()).isEqualTo(1);
    assertThat(b.output("wf-1", String.class)).isEqualTo("7:done");
  }

  @Test
  void keepsTheLeaseDuringAStepThatTakesLongerThanIt() throws Exception {
    WorkflowEngine short1 =
        new WorkflowEngine(InstantSource.system(), store, Duration.ofMillis(300));
    WorkflowEngine short2 =
        new WorkflowEngine(InstantSource.system(), store, Duration.ofMillis(300));
    CountDownLatch inStep = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    AtomicInteger runs = new AtomicInteger();
    WorkflowHandler<String, String> slow =
        (ctx, id) ->
            ctx.step("slow", String.class, () -> {
              runs.incrementAndGet();
              inStep.countDown();
              await(release);
              return id;
            });
    short1.register("slow", String.class, slow);
    short2.register("slow", String.class, slow);
    CompletableFuture<WorkflowInstance> run =
        CompletableFuture.supplyAsync(() -> short1.start("slow", "7"));
    await(inStep);
    for (int i = 0; i < 10; i++) {
      Thread.sleep(100);
      assertThat(short2.resumeDueTimers()).isZero();
    }
    release.countDown();
    assertThat(run.get(5, TimeUnit.SECONDS).status()).isEqualTo(WorkflowStatus.COMPLETED);
    assertThat(runs).hasValue(1);
  }

  @Test
  void wakesOtherTimersWhenOneWorkflowIsNotRegisteredHere() {
    WorkflowHandler<String, String> nap =
        (ctx, id) -> {
          ctx.sleep("nap", Duration.ofHours(1));
          return id;
        };
    a.register("new", String.class, nap);
    register("old", nap);
    String unknown = a.start("new", "1").id();
    String known = a.start("old", "2").id();
    clock.advance(Duration.ofHours(1));

    assertThat(b.resumeDueTimers()).isEqualTo(1);
    assertThat(b.find(known).status()).isEqualTo(WorkflowStatus.COMPLETED);
    assertThat(b.find(unknown).status()).isEqualTo(WorkflowStatus.WAITING);
  }

  private static void await(CountDownLatch latch) throws InterruptedException {
    assertThat(latch.await(5, TimeUnit.SECONDS)).isTrue();
  }
}
