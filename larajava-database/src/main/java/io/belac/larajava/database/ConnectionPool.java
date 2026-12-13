package io.belac.larajava.database;

import io.belac.larajava.concurrent.Threads;
import java.sql.Connection;
import java.sql.Driver;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.SQLNonTransientConnectionException;
import java.sql.SQLTransientConnectionException;
import java.time.Duration;
import java.util.Properties;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/// A JDBC connection pool made for one virtual thread per request.
///
/// A general-purpose pool keeps a per-thread list of the connections a thread used last and
/// wraps each connection, statement and result set in a proxy. A virtual thread borrows once
/// or a few times and ends, so the list is built and thrown away each time, and the proxies
/// are garbage on every query. Here:
///
/// - Borrowers wait on a semaphore that is not fair: a thread that asks just as a connection
///   comes back may take it ahead of the queue. A request that runs three statements in a
///   row then usually gets the connection it has just returned, without a waiter having to be
///   woken first. Strict first-come-first-served measured 10% slower on a paginated read for
///   the same tail latency (`docs/performance.md`).
/// - Idle connections sit in a stack. The one used last is taken first, and the rest age
///   until [#tend()] closes them.
/// - A borrower gets the driver's own connection inside a [PooledConnection] that lives as
///   long as the connection does. Nothing is allocated to borrow or to return.
/// - There is no per-thread state and no thread: housekeeping is one task on the application's
///   scheduler, which hands the work to a virtual thread.
///
/// Every connection is either in the idle stack or held by the owner of one permit, so there
/// are never more than `max` of them.
final class ConnectionPool {

  private static final Logger LOG = LoggerFactory.getLogger(Database.class);

  /// A connection borrowed again within this time is trusted without asking the server.
  private static final long TRUSTED_NANOS = TimeUnit.MILLISECONDS.toNanos(500);

  private static final long LIFETIME_NANOS = TimeUnit.MINUTES.toNanos(30);
  private static final int VALIDATION_SECONDS = 5;

  private final Driver driver;
  private final String url;
  private final Properties properties;
  private final long timeoutNanos;
  private final long idleNanos;
  private final Semaphore permits;
  private final ConcurrentLinkedDeque<PooledConnection> idle = new ConcurrentLinkedDeque<>();
  private final AtomicInteger open = new AtomicInteger();
  private final AtomicInteger opened = new AtomicInteger();
  private final AtomicBoolean tending = new AtomicBoolean();
  private final ThreadFactory helpers = Threads.virtual("db-pool");
  private final ScheduledFuture<?> housekeeping;
  private volatile int max;
  private volatile int minIdle;
  private volatile boolean closed;

  /// `properties` go to the driver as they are, the user and password among them.
  ConnectionPool(
      String url,
      Properties properties,
      int max,
      int minIdle,
      Duration timeout,
      Duration idleTimeout,
      Threads threads)
      throws SQLException {
    this.driver = DriverManager.getDriver(url);
    this.url = url;
    this.properties = properties;
    this.max = max;
    this.minIdle = minIdle;
    this.timeoutNanos = timeout.toNanos();
    this.idleNanos = idleTimeout.toNanos();
    this.permits = new Semaphore(max);
    long seconds = idleNanos > 0 ? Math.clamp(idleTimeout.toSeconds() / 2, 1, 30) : 30;
    this.housekeeping =
        threads
            .scheduler()
            .scheduleWithFixedDelay(this::tendOnAVirtualThread, seconds, seconds, TimeUnit.SECONDS);
  }

  /// A connection for the caller alone, until [#release] or [#discard]. Waits up to the
  /// connection timeout for one to be free.
  PooledConnection acquire() throws SQLException {
    if (closed) {
      throw new SQLNonTransientConnectionException("the connection pool is closed");
    }
    try {
      if (!permits.tryAcquire(timeoutNanos, TimeUnit.NANOSECONDS)) {
        throw new SQLTransientConnectionException(
            "no database connection became free within "
                + TimeUnit.NANOSECONDS.toMillis(timeoutNanos)
                + " ms (DB_CONNECTION_TIMEOUT); all "
                + max
                + " (DB_MAX_CONNECTIONS) are in use");
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new SQLTransientConnectionException(
          "interrupted while waiting for a database connection", e);
    }
    try {
      long now = System.nanoTime();
      PooledConnection pooled;
      while ((pooled = idle.pollFirst()) != null) {
        if (usable(pooled, now)) {
          pooled.lastUsedNanos = now;
          return pooled;
        }
        retire(pooled);
      }
      return connect(now);
    } catch (SQLException | RuntimeException | Error e) {
      permits.release();
      throw e;
    }
  }

  /// Hands back a connection that is in a clean state: no open transaction, auto-commit on.
  void release(PooledConnection pooled) {
    if (closed) {
      retire(pooled);
    } else {
      idle.addFirst(pooled);
      if (closed && idle.remove(pooled)) {
        retire(pooled); // close() drained the stack before this one arrived
      }
    }
    permits.release();
  }

  /// Closes a borrowed connection whose state is unknown instead of pooling it again.
  void discard(PooledConnection pooled) {
    retire(pooled);
    permits.release();
  }

  /// From now on at most one connection, for a database that allows no more.
  void limitToOne() {
    int surplus = max - 1;
    if (surplus > 0) {
      permits.acquireUninterruptibly(surplus);
      max = 1;
    }
    minIdle = Math.min(1, minIdle);
    PooledConnection pooled;
    while (idle.size() > 1 && (pooled = idle.pollLast()) != null) {
      retire(pooled);
    }
  }

  /// How many connections are open, borrowed or idle.
  int open() {
    return open.get();
  }

  boolean isClosed() {
    return closed;
  }

  /// Closes the idle connections now and each borrowed one when it comes back.
  void close() {
    closed = true;
    housekeeping.cancel(false);
    drain();
  }

  private void drain() {
    PooledConnection pooled;
    while ((pooled = idle.pollFirst()) != null) {
      retire(pooled);
    }
  }

  private boolean usable(PooledConnection pooled, long now) {
    if (now - pooled.createdNanos > pooled.lifetimeNanos) {
      return false;
    }
    if (now - pooled.lastUsedNanos <= TRUSTED_NANOS) {
      return true;
    }
    try {
      return pooled.connection.isValid(VALIDATION_SECONDS);
    } catch (SQLException e) {
      return false;
    }
  }

  private PooledConnection connect(long now) throws SQLException {
    Connection connection = driver.connect(url, properties);
    if (connection == null) {
      throw new SQLNonTransientConnectionException("the JDBC driver refused the database URL");
    }
    open.incrementAndGet();
    // Connections opened together would otherwise all reach their lifetime together.
    long sooner = (opened.getAndIncrement() & 15) * (LIFETIME_NANOS / 640);
    return new PooledConnection(connection, now, LIFETIME_NANOS - sooner);
  }

  private void retire(PooledConnection pooled) {
    open.decrementAndGet();
    try {
      pooled.connection.close();
    } catch (SQLException e) {
      // The connection is being thrown away; the server drops its end either way.
    }
  }

  /// Closing and opening connections can wait on the network, and the scheduler has one
  /// worker for every timer in the application, so the work moves off it.
  private void tendOnAVirtualThread() {
    if (!closed && tending.compareAndSet(false, true)) {
      helpers.newThread(this::tend).start();
    }
  }

  /// Closes connections idle for longer than the idle timeout, down to the minimum, and
  /// opens connections up to the minimum. Holds a permit while it handles a connection, so
  /// the pool's limit holds; when every permit is taken nothing is idle and it has no work.
  void tend() {
    try {
      if (closed || !permits.tryAcquire()) {
        return;
      }
      try {
        long now = System.nanoTime();
        PooledConnection oldest;
        while (idleNanos > 0 && open.get() > minIdle && (oldest = idle.pollLast()) != null) {
          if (now - oldest.lastUsedNanos <= idleNanos) {
            idle.addLast(oldest);
            break;
          }
          retire(oldest);
        }
        while (!closed && open.get() < minIdle) {
          idle.addLast(connect(now));
        }
        if (closed) {
          drain(); // close() ran while a connection was being opened
        }
      } catch (SQLException e) {
        LOG.atWarn()
            .setMessage("opening a database connection to keep the minimum idle failed")
            .setCause(e)
            .log();
      } finally {
        permits.release();
      }
    } finally {
      tending.set(false);
    }
  }
}
