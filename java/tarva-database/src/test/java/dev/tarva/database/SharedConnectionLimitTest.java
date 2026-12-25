package dev.tarva.database;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.tarva.concurrent.Threads;
import java.nio.file.Path;
import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

@Timeout(60)
class SharedConnectionLimitTest {

  @TempDir Path dir;

  private Threads threads;
  private final List<ConnectionPool> pools = new ArrayList<>();

  @BeforeEach
  void start() {
    threads = Threads.create(1);
  }

  @AfterEach
  void stop() {
    pools.forEach(ConnectionPool::close);
    threads.close();
  }

  private ConnectionPool pool(String name, SharedConnectionLimit limit, Duration timeout)
      throws SQLException {
    return pool("jdbc:sqlite:" + dir.resolve(name + ".db").toAbsolutePath(), limit, timeout, 0);
  }

  private ConnectionPool pool(
      String url, SharedConnectionLimit limit, Duration timeout, int minIdle) throws SQLException {
    ConnectionPool pool =
        new ConnectionPool(
            url,
            new Properties(),
            100,
            minIdle,
            timeout,
            Duration.ofSeconds(60),
            Duration.ofMinutes(30),
            Duration.ZERO,
            Duration.ZERO,
            threads,
            limit);
    pools.add(pool);
    return pool;
  }

  private static List<PooledConnection> borrow(ConnectionPool pool, int count) throws SQLException {
    List<PooledConnection> held = new ArrayList<>();
    for (int i = 0; i < count; i++) {
      held.add(pool.acquire());
    }
    return held;
  }

  private static CompletableFuture<PooledConnection> borrowLater(ConnectionPool pool) {
    CompletableFuture<PooledConnection> result = new CompletableFuture<>();
    Thread.startVirtualThread(
        () -> {
          try {
            result.complete(pool.acquire());
          } catch (Throwable t) {
            result.completeExceptionally(t);
          }
        });
    return result;
  }

  private static void awaitWaiting(SharedConnectionLimit limit, int count) throws Exception {
    while (limit.waiting() != count) {
      Thread.sleep(1);
    }
  }

  @Test
  void aBusyDatabaseTakesTheOverflowButNotAnothersGuarantee() throws Exception {
    SharedConnectionLimit limit = new SharedConnectionLimit(12, 4, 2);
    ConnectionPool busy = pool("busy", limit, Duration.ofMillis(50));
    ConnectionPool quiet = pool("quiet", limit, Duration.ofMillis(50));

    List<PooledConnection> held = borrow(busy, 8); // 4 guaranteed and all 4 of the overflow
    assertThatThrownBy(busy::acquire)
        .isInstanceOf(SQLTransientConnectionException.class)
        .hasMessageContaining("shared connection limit");

    List<PooledConnection> guaranteed = borrow(quiet, 4);
    assertThat(limit.open()).isEqualTo(12);
    assertThatThrownBy(quiet::acquire).isInstanceOf(SQLTransientConnectionException.class);
    assertThat(limit.waiting()).isZero();

    held.forEach(busy::release);
    guaranteed.forEach(quiet::release);
  }

  @Test
  void anIdleOverflowConnectionIsClosedForAnotherDatabase() throws Exception {
    SharedConnectionLimit limit = new SharedConnectionLimit(6, 2, 2);
    ConnectionPool a = pool("a", limit, Duration.ofSeconds(5));
    ConnectionPool b = pool("b", limit, Duration.ofSeconds(5));
    borrow(a, 4).forEach(a::release);
    assertThat(a.open()).isEqualTo(4);

    List<PooledConnection> held = borrow(b, 4);

    assertThat(a.open()).isEqualTo(2); // never below its guarantee
    assertThat(b.open()).isEqualTo(4);
    assertThat(limit.open()).isEqualTo(6);
    held.forEach(b::release);
  }

  @Test
  void aWaiterGetsItsOwnPoolsConnectionWhenItComesBack() throws Exception {
    SharedConnectionLimit limit = new SharedConnectionLimit(2, 1, 2);
    ConnectionPool a = pool("a", limit, Duration.ofSeconds(5));
    PooledConnection held = a.acquire();
    CompletableFuture<PooledConnection> waiter = borrowLater(a);
    awaitWaiting(limit, 1);

    a.release(held);

    assertThat(waiter.get(5, TimeUnit.SECONDS)).isSameAs(held);
    a.release(held);
  }

  @Test
  void aDatabaseThatKeepsItsConnectionsBusyCannotStarveAnother() throws Exception {
    SharedConnectionLimit limit = new SharedConnectionLimit(3, 1, 2);
    ConnectionPool a = pool("a", limit, Duration.ofSeconds(10));
    ConnectionPool b = pool("b", limit, Duration.ofSeconds(10));
    AtomicBoolean stop = new AtomicBoolean();
    CountDownLatch started = new CountDownLatch(6);
    CountDownLatch ended = new CountDownLatch(6);
    List<Throwable> failures = new CopyOnWriteArrayList<>();
    for (int i = 0; i < 6; i++) {
      Thread.startVirtualThread(
          () -> {
            try {
              while (!stop.get()) {
                PooledConnection pooled = a.acquire();
                started.countDown();
                Thread.sleep(1);
                a.release(pooled);
              }
            } catch (Throwable t) {
              failures.add(t);
            } finally {
              ended.countDown();
            }
          });
    }
    assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();
    PooledConnection first = b.acquire();

    PooledConnection second = borrowLater(b).get(8, TimeUnit.SECONDS);

    stop.set(true);
    assertThat(ended.await(15, TimeUnit.SECONDS)).isTrue();
    assertThat(failures).isEmpty();
    b.release(first);
    b.release(second);
  }

  @Test
  void aFailedConnectGivesItsRoomBack() throws Exception {
    SharedConnectionLimit limit = new SharedConnectionLimit(1, 1, 1);
    ConnectionPool broken =
        pool(
            "jdbc:sqlite:" + dir.resolve("missing/none.db").toAbsolutePath(),
            limit,
            Duration.ofSeconds(1),
            0);
    for (int i = 0; i < 3; i++) {
      assertThatThrownBy(broken::acquire).hasMessageNotContaining("shared connection limit");
    }
    assertThat(limit.open()).isZero();
  }

  @Test
  void aSmallerLimitIsReachedAsConnectionsComeBack() throws Exception {
    SharedConnectionLimit limit = new SharedConnectionLimit(8, 2, 1);
    ConnectionPool a = pool("a", limit, Duration.ofMillis(50));
    List<PooledConnection> held = borrow(a, 8);

    limit.resize(4, 1);
    held.forEach(a::release);

    assertThat(a.open()).isEqualTo(4);
    assertThat(limit.open()).isEqualTo(4);

    limit.resize(8, 1);
    borrow(a, 8).forEach(a::release);
    assertThat(limit.open()).isEqualTo(8);
  }

  @Test
  void refusesALimitThatCannotKeepTheGuarantee() throws Exception {
    assertThatThrownBy(() -> new SharedConnectionLimit(100, 4, 30))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("at least 120");
    SharedConnectionLimit limit = new SharedConnectionLimit(5, 4, 1);
    assertThatThrownBy(() -> limit.resize(5, 2)).isInstanceOf(IllegalArgumentException.class);

    pool("a", limit, Duration.ofSeconds(1));
    assertThatThrownBy(() -> pool("b", limit, Duration.ofSeconds(1)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(limit.databases()).isEqualTo(1);
  }

  @Test
  void aClosedPoolGivesItsRoomBack() throws Exception {
    SharedConnectionLimit limit = new SharedConnectionLimit(4, 1, 2);
    ConnectionPool a = pool("a", limit, Duration.ofSeconds(5));
    ConnectionPool b = pool("b", limit, Duration.ofSeconds(5));
    List<PooledConnection> held = borrow(a, 3);
    a.release(held.removeFirst());
    a.close();
    held.forEach(a::release);

    borrow(b, 3).forEach(b::release);
    assertThat(limit.open()).isEqualTo(3);
  }

  @Test
  void housekeepingWarmsNoMoreThanTheLimitAllows() throws Exception {
    SharedConnectionLimit limit = new SharedConnectionLimit(3, 1, 2);
    ConnectionPool a =
        pool("jdbc:sqlite:" + dir.resolve("a.db"), limit, Duration.ofSeconds(1), 10);
    a.tend();
    assertThat(a.open()).isEqualTo(2); // the other database's guarantee stays free
  }

  @Test
  void theTotalHoldsUnderLoad() throws Exception {
    SharedConnectionLimit limit = new SharedConnectionLimit(9, 2, 3);
    List<ConnectionPool> all =
        List.of(
            pool("a", limit, Duration.ofSeconds(20)),
            pool("b", limit, Duration.ofSeconds(20)),
            pool("c", limit, Duration.ofSeconds(20)));
    List<Throwable> failures = new CopyOnWriteArrayList<>();
    CountDownLatch done = new CountDownLatch(60);
    AtomicInteger borrowed = new AtomicInteger();
    AtomicInteger mostBorrowed = new AtomicInteger();
    AtomicInteger mostOpen = new AtomicInteger();
    for (int i = 0; i < 60; i++) {
      ConnectionPool pool = all.get(i % 3);
      Thread.startVirtualThread(
          () -> {
            try {
              for (int n = 0; n < 50; n++) {
                PooledConnection pooled = pool.acquire();
                // Counted here: adding up the pools one by one can count a connection twice.
                mostBorrowed.accumulateAndGet(borrowed.incrementAndGet(), Math::max);
                mostOpen.accumulateAndGet(limit.open(), Math::max);
                Thread.yield();
                borrowed.decrementAndGet();
                pool.release(pooled);
              }
            } catch (Throwable t) {
              failures.add(t);
            } finally {
              done.countDown();
            }
          });
    }
    assertThat(done.await(50, TimeUnit.SECONDS)).isTrue();
    assertThat(failures).isEmpty();
    assertThat(mostBorrowed.get()).isLessThanOrEqualTo(9);
    assertThat(mostOpen.get()).isLessThanOrEqualTo(9);
    assertThat(limit.waiting()).isZero();
    assertThat(limit.open()).isEqualTo(all.stream().mapToInt(ConnectionPool::open).sum());
  }
}
