package io.belac.larajava.database;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.belac.larajava.concurrent.Threads;
import java.nio.file.Path;
import java.sql.SQLException;
import java.sql.SQLNonTransientConnectionException;
import java.sql.SQLTransientConnectionException;
import java.time.Duration;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ConnectionPoolTest {

  @TempDir Path dir;

  private Threads threads;

  @BeforeEach
  void start() {
    threads = Threads.create(1);
  }

  @AfterEach
  void stop() {
    threads.close();
  }

  private ConnectionPool pool(int max, int minIdle, Duration timeout, Duration idleTimeout)
      throws SQLException {
    return new ConnectionPool(
        "jdbc:sqlite:" + dir.resolve("pool.db").toAbsolutePath(),
        new Properties(),
        max,
        minIdle,
        timeout,
        idleTimeout,
        threads);
  }

  @Test
  void aReturnedConnectionIsBorrowedAgain() throws Exception {
    ConnectionPool pool = pool(4, 0, Duration.ofSeconds(1), Duration.ofSeconds(60));
    try {
      PooledConnection first = pool.acquire();
      pool.release(first);
      PooledConnection second = pool.acquire();

      assertThat(second).isSameAs(first);
      assertThat(pool.open()).isEqualTo(1);
      pool.release(second);
    } finally {
      pool.close();
    }
  }

  @Test
  void theConnectionUsedLastIsTakenFirst() throws Exception {
    ConnectionPool pool = pool(4, 0, Duration.ofSeconds(1), Duration.ofSeconds(60));
    try {
      PooledConnection a = pool.acquire();
      PooledConnection b = pool.acquire();
      pool.release(a);
      pool.release(b);

      PooledConnection next = pool.acquire();
      assertThat(next).isSameAs(b);
      assertThat(pool.open()).isEqualTo(2);
      pool.release(next);
    } finally {
      pool.close();
    }
  }

  @Test
  void neverOpensMoreThanTheLimit() throws Exception {
    ConnectionPool pool = pool(3, 0, Duration.ofSeconds(5), Duration.ofSeconds(60));
    List<Throwable> failures = new CopyOnWriteArrayList<>();
    List<Integer> seen = new CopyOnWriteArrayList<>();
    CountDownLatch done = new CountDownLatch(40);
    try {
      for (int i = 0; i < 40; i++) {
        Thread.startVirtualThread(() -> {
          try {
            for (int n = 0; n < 25; n++) {
              PooledConnection pooled = pool.acquire();
              seen.add(pool.open());
              pool.release(pooled);
            }
          } catch (Throwable t) {
            failures.add(t);
          } finally {
            done.countDown();
          }
        });
      }
      assertThat(done.await(30, TimeUnit.SECONDS)).isTrue();

      assertThat(failures).isEmpty();
      assertThat(seen).hasSize(1000).allMatch(open -> open >= 1 && open <= 3);
    } finally {
      pool.close();
    }
  }

  @Test
  void aBorrowerWaitsForAConnectionToComeBack() throws Exception {
    ConnectionPool pool = pool(1, 0, Duration.ofSeconds(5), Duration.ofSeconds(60));
    try {
      PooledConnection held = pool.acquire();
      List<PooledConnection> got = new CopyOnWriteArrayList<>();
      Thread waiter = Thread.startVirtualThread(() -> {
        try {
          got.add(pool.acquire());
        } catch (SQLException e) {
          throw new IllegalStateException(e);
        }
      });
      while (waiter.getState() != Thread.State.TIMED_WAITING) {
        Thread.onSpinWait();
      }
      assertThat(got).isEmpty();

      pool.release(held);
      waiter.join();

      assertThat(got).containsExactly(held);
      pool.release(held);
    } finally {
      pool.close();
    }
  }

  @Test
  void failsWhenNoConnectionComesFreeInTime() throws Exception {
    ConnectionPool pool = pool(1, 0, Duration.ofMillis(50), Duration.ofSeconds(60));
    try {
      PooledConnection held = pool.acquire();

      assertThatThrownBy(pool::acquire)
          .isInstanceOf(SQLTransientConnectionException.class)
          .hasMessageContaining("DB_CONNECTION_TIMEOUT")
          .hasMessageContaining("DB_MAX_CONNECTIONS");

      pool.release(held);
      pool.release(pool.acquire());
    } finally {
      pool.close();
    }
  }

  @Test
  void aDiscardedConnectionIsClosedAndReplaced() throws Exception {
    ConnectionPool pool = pool(1, 0, Duration.ofSeconds(1), Duration.ofSeconds(60));
    try {
      PooledConnection broken = pool.acquire();
      pool.discard(broken);

      assertThat(broken.connection.isClosed()).isTrue();
      assertThat(pool.open()).isZero();

      PooledConnection fresh = pool.acquire();
      assertThat(fresh).isNotSameAs(broken);
      assertThat(fresh.connection.isClosed()).isFalse();
      pool.release(fresh);
    } finally {
      pool.close();
    }
  }

  @Test
  void aConnectionClosedWhileIdleIsReplacedWhenBorrowed() throws Exception {
    ConnectionPool pool = pool(1, 0, Duration.ofSeconds(1), Duration.ofSeconds(60));
    try {
      PooledConnection first = pool.acquire();
      pool.release(first);
      first.connection.close();
      first.lastUsedNanos = System.nanoTime() - TimeUnit.SECONDS.toNanos(2);

      PooledConnection second = pool.acquire();

      assertThat(second).isNotSameAs(first);
      assertThat(second.connection.isValid(1)).isTrue();
      assertThat(pool.open()).isEqualTo(1);
      pool.release(second);
    } finally {
      pool.close();
    }
  }

  @Test
  void idleConnectionsCloseDownToTheMinimum() throws Exception {
    ConnectionPool pool = pool(4, 1, Duration.ofSeconds(1), Duration.ofSeconds(1));
    try {
      PooledConnection a = pool.acquire();
      PooledConnection b = pool.acquire();
      PooledConnection c = pool.acquire();
      long longAgo = System.nanoTime() - TimeUnit.SECONDS.toNanos(5);
      a.lastUsedNanos = longAgo;
      b.lastUsedNanos = longAgo;
      c.lastUsedNanos = longAgo;
      pool.release(a);
      pool.release(b);
      pool.release(c);

      pool.tend();

      assertThat(pool.open()).isEqualTo(1);
      assertThat(a.connection.isClosed()).isTrue();
      assertThat(b.connection.isClosed()).isTrue();
      assertThat(c.connection.isClosed()).isFalse();
    } finally {
      pool.close();
    }
  }

  @Test
  void opensConnectionsUpToTheMinimum() throws Exception {
    ConnectionPool pool = pool(4, 2, Duration.ofSeconds(1), Duration.ofSeconds(60));
    try {
      assertThat(pool.open()).isZero();

      pool.tend();

      assertThat(pool.open()).isEqualTo(2);
    } finally {
      pool.close();
    }
  }

  @Test
  void limitedToOneItLendsOneAtATime() throws Exception {
    ConnectionPool pool = pool(4, 2, Duration.ofMillis(50), Duration.ofSeconds(60));
    try {
      pool.limitToOne();
      PooledConnection only = pool.acquire();

      assertThatThrownBy(pool::acquire).isInstanceOf(SQLTransientConnectionException.class);
      pool.release(only);
    } finally {
      pool.close();
    }
  }

  @Test
  void closingClosesIdleConnectionsAndBorrowedOnesWhenTheyComeBack() throws Exception {
    ConnectionPool pool = pool(4, 0, Duration.ofSeconds(1), Duration.ofSeconds(60));
    PooledConnection idle = pool.acquire();
    PooledConnection borrowed = pool.acquire();
    pool.release(idle);

    pool.close();

    assertThat(pool.isClosed()).isTrue();
    assertThat(idle.connection.isClosed()).isTrue();
    assertThat(borrowed.connection.isClosed()).isFalse();
    pool.release(borrowed);
    assertThat(borrowed.connection.isClosed()).isTrue();
    assertThat(pool.open()).isZero();
    assertThatThrownBy(pool::acquire).isInstanceOf(SQLNonTransientConnectionException.class);
  }
}
