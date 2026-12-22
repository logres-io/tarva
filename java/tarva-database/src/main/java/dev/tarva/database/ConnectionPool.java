package dev.tarva.database;

import dev.tarva.concurrent.Threads;
import java.sql.Connection;
import java.sql.Driver;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.SQLNonTransientConnectionException;
import java.sql.SQLTransientConnectionException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;
import org.jspecify.annotations.Nullable;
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
///   until [#tend()] closes them or validates them via `keepaliveTime`.
/// - A borrower gets the driver's own connection inside a [PooledConnection] that lives as
///   long as the connection does. Nothing is allocated to borrow or to return.
/// - There is no per-thread state and no dedicated platform thread: housekeeping is one task
///   on the application's scheduler, which hands the work to a virtual thread.
///
/// Every connection is either in the idle stack or held by the owner of one permit, so there
/// are never more than `max` of them.
final class ConnectionPool {

  private static final Logger LOG = LoggerFactory.getLogger(Database.class);

  /// A connection borrowed again within this time is trusted without asking the server.
  private static final long TRUSTED_NANOS = TimeUnit.MILLISECONDS.toNanos(500);

  static final Duration DEFAULT_MAX_LIFETIME = Duration.ofMinutes(30);
  private static final int VALIDATION_SECONDS = 5;

  private final Driver driver;
  private final String url;
  private final Properties properties;
  private final long timeoutNanos;
  private final long idleNanos;
  private final long maxLifetimeNanos;
  private final long keepaliveNanos;
  private final long leakDetectionNanos;
  private final Semaphore permits;
  private final SharedConnectionLimit.@Nullable Member shared;
  private final ConcurrentLinkedDeque<PooledConnection> idle = new ConcurrentLinkedDeque<>();
  private final AtomicInteger open = new AtomicInteger();
  private final AtomicInteger active = new AtomicInteger();
  private final AtomicInteger opened = new AtomicInteger();
  private final LongAdder totalBorrows = new LongAdder();
  private final LongAdder totalTimeouts = new LongAdder();
  private final LongAdder totalCreated = new LongAdder();
  private final LongAdder totalRetired = new LongAdder();
  private final LongAdder totalLeaks = new LongAdder();
  private final AtomicBoolean tending = new AtomicBoolean();
  private final ThreadFactory helpers = Threads.virtual("db-pool");
  private final ScheduledExecutorService scheduler;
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
    this(
        url,
        properties,
        max,
        minIdle,
        timeout,
        idleTimeout,
        DEFAULT_MAX_LIFETIME,
        Duration.ZERO,
        Duration.ZERO,
        threads,
        null);
  }

  /// Adds `maxLifetime`, `keepaliveTime`, and `leakDetectionThreshold`.
  ConnectionPool(
      String url,
      Properties properties,
      int max,
      int minIdle,
      Duration timeout,
      Duration idleTimeout,
      Duration maxLifetime,
      Duration keepaliveTime,
      Duration leakDetectionThreshold,
      Threads threads)
      throws SQLException {
    this(
        url,
        properties,
        max,
        minIdle,
        timeout,
        idleTimeout,
        maxLifetime,
        keepaliveTime,
        leakDetectionThreshold,
        threads,
        null);
  }

  /// Full constructor with configurable `maxLifetime`, `keepaliveTime`, and `leakDetectionThreshold`,
  /// and optionally a limit shared with other pools.
  ConnectionPool(
      String url,
      Properties properties,
      int max,
      int minIdle,
      Duration timeout,
      Duration idleTimeout,
      Duration maxLifetime,
      Duration keepaliveTime,
      Duration leakDetectionThreshold,
      Threads threads,
      @Nullable SharedConnectionLimit limit)
      throws SQLException {
    this.driver = DriverManager.getDriver(url);
    this.url = url;
    this.properties = properties;
    this.max = max;
    this.minIdle = minIdle;
    this.timeoutNanos = timeout.toNanos();
    this.idleNanos = idleTimeout.toNanos();
    this.maxLifetimeNanos = maxLifetime.toNanos();
    this.keepaliveNanos = keepaliveTime.toNanos();
    this.leakDetectionNanos = leakDetectionThreshold.toNanos();
    this.permits = new Semaphore(max);
    this.shared = limit == null ? null : limit.join(this);
    this.scheduler = threads.scheduler();
    long seconds = tendIntervalSeconds(idleTimeout, keepaliveTime, maxLifetime);
    this.housekeeping =
        scheduler.scheduleWithFixedDelay(
            this::tendOnAVirtualThread, seconds, seconds, TimeUnit.SECONDS);
  }

  private static long tendIntervalSeconds(
      Duration idleTimeout, Duration keepaliveTime, Duration maxLifetime) {
    long interval = 30L;
    if (!idleTimeout.isZero()) {
      interval = Math.min(interval, Math.clamp(idleTimeout.toSeconds() / 2, 1, 30));
    }
    if (!keepaliveTime.isZero()) {
      interval = Math.min(interval, Math.clamp(keepaliveTime.toSeconds() / 2, 1, 30));
    }
    if (!maxLifetime.isZero()) {
      interval = Math.min(interval, Math.clamp(maxLifetime.toSeconds() / 4, 1, 30));
    }
    return interval;
  }

  /// A connection for the caller alone, until [#release] or [#discard]. Waits up to the
  /// connection timeout for one to be free.
  PooledConnection acquire() throws SQLException {
    if (closed) {
      throw new SQLNonTransientConnectionException("the connection pool is closed");
    }
    long deadline = shared == null ? 0L : System.nanoTime() + timeoutNanos;
    try {
      if (!permits.tryAcquire(timeoutNanos, TimeUnit.NANOSECONDS)) {
        totalTimeouts.increment();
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
      while (true) {
        long now = System.nanoTime();
        PooledConnection pooled;
        while ((pooled = idle.pollFirst()) != null) {
          if (usable(pooled, now)) {
            pooled.lastUsedNanos = now;
            pooled.lastValidatedNanos = now;
            return markBorrowed(pooled);
          }
          retire(pooled);
        }
        if (shared == null || takeSharedSlot(shared, deadline)) {
          return markBorrowed(connect(now));
        }
      }
    } catch (SQLException | RuntimeException | Error e) {
      permits.release();
      throw e;
    }
  }

  /// False when a connection of this pool may have come back meanwhile.
  private boolean takeSharedSlot(SharedConnectionLimit.Member member, long deadline)
      throws SQLException {
    try {
      if (member.takeOrWait(deadline)) {
        return true;
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new SQLTransientConnectionException(
          "interrupted while waiting for a database connection", e);
    }
    if (closed) {
      throw new SQLNonTransientConnectionException("the connection pool is closed");
    }
    if (idle.isEmpty() && System.nanoTime() - deadline >= 0) {
      totalTimeouts.increment();
      throw new SQLTransientConnectionException(
          "no database connection became free within "
              + TimeUnit.NANOSECONDS.toMillis(timeoutNanos)
              + " ms (DB_CONNECTION_TIMEOUT); this database uses its guaranteed connections and"
              + " the rest of the shared connection limit is in use");
    }
    return false;
  }

  private PooledConnection markBorrowed(PooledConnection pooled) {
    active.incrementAndGet();
    totalBorrows.increment();
    if (leakDetectionNanos > 0) {
      long thresholdMs = TimeUnit.NANOSECONDS.toMillis(leakDetectionNanos);
      Throwable stack = new Exception("Connection leak detection triggered");
      pooled.leakTask =
          scheduler.schedule(
              () -> {
                totalLeaks.increment();
                LOG.atWarn()
                    .setMessage("database connection held longer than DB_LEAK_DETECTION")
                    .addKeyValue("threshold_ms", thresholdMs)
                    .setCause(stack)
                    .log();
              },
              leakDetectionNanos,
              TimeUnit.NANOSECONDS);
    }
    return pooled;
  }

  private static void cancelLeakTask(PooledConnection pooled) {
    ScheduledFuture<?> task = pooled.leakTask;
    if (task != null) {
      pooled.leakTask = null;
      task.cancel(false);
    }
  }

  /// Hands back a connection that is in a clean state: no open transaction, auto-commit on.
  void release(PooledConnection pooled) {
    cancelLeakTask(pooled);
    active.decrementAndGet();
    if (closed) {
      retire(pooled);
    } else if (shared != null && shared.shouldYield()) {
      closePhysical(pooled);
      shared.yieldSlot();
    } else {
      idle.addFirst(pooled);
      if (closed && idle.remove(pooled)) {
        retire(pooled); // close() drained the stack before this one arrived
      } else if (shared != null) {
        shared.idleArrived();
      }
    }
    permits.release();
  }

  /// Closes a borrowed connection whose state is unknown instead of pooling it again.
  void discard(PooledConnection pooled) {
    cancelLeakTask(pooled);
    active.decrementAndGet();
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

  /// Live snapshot of pool occupancy and lifetime counters.
  PoolStats stats() {
    int openNow = open.get();
    int activeNow = Math.max(0, active.get());
    int idleNow = Math.max(0, openNow - activeNow);
    return new PoolStats(
        max,
        openNow,
        activeNow,
        idleNow,
        permits.getQueueLength(),
        totalBorrows.sum(),
        totalTimeouts.sum(),
        totalCreated.sum(),
        totalRetired.sum(),
        totalLeaks.sum());
  }

  boolean isClosed() {
    return closed;
  }

  /// Closes the idle connections now and each borrowed one when it comes back.
  void close() {
    closed = true;
    housekeeping.cancel(false);
    drain();
    if (shared != null) {
      shared.leave();
    }
  }

  boolean hasIdle() {
    return !idle.isEmpty();
  }

  /// For [SharedConnectionLimit]: takes the idle connection unused for longest out of the pool.
  @Nullable PooledConnection takeOldestIdle() {
    return idle.pollLast();
  }

  /// Closes a connection from [#takeOldestIdle()], whose slot already belongs to another pool.
  void closeReclaimed(PooledConnection pooled) {
    closePhysical(pooled);
  }

  private void drain() {
    PooledConnection pooled;
    while ((pooled = idle.pollFirst()) != null) {
      retire(pooled);
    }
  }

  private boolean usable(PooledConnection pooled, long now) {
    if (pooled.lifetimeNanos > 0 && now - pooled.createdNanos > pooled.lifetimeNanos) {
      return false;
    }
    if (now - pooled.lastValidatedNanos <= TRUSTED_NANOS) {
      return true;
    }
    try {
      return pooled.connection.isValid(VALIDATION_SECONDS);
    } catch (SQLException e) {
      return false;
    }
  }

  /// Opens a connection. With a shared limit the caller has taken a slot, which goes back if
  /// this fails.
  private PooledConnection connect(long now) throws SQLException {
    Connection connection = null;
    try {
      connection = driver.connect(url, properties);
      if (connection == null) {
        throw new SQLNonTransientConnectionException("the JDBC driver refused the database URL");
      }
    } finally {
      if (connection == null && shared != null) {
        shared.give();
      }
    }
    open.incrementAndGet();
    totalCreated.increment();
    long lifetime = 0L;
    if (maxLifetimeNanos > 0) {
      // Connections opened together would otherwise all reach their lifetime together (up to ~2.5% jitter).
      long sooner = (opened.getAndIncrement() & 15) * (maxLifetimeNanos / 640);
      lifetime = Math.max(1L, maxLifetimeNanos - sooner);
    }
    return new PooledConnection(connection, now, lifetime);
  }

  private void retire(PooledConnection pooled) {
    closePhysical(pooled);
    if (shared != null) {
      shared.give();
    }
  }

  private void closePhysical(PooledConnection pooled) {
    open.decrementAndGet();
    totalRetired.increment();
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

  /// Proactively retires idle connections past `maxLifetime`, closes idle connections past
  /// `idleTimeout` down to `minIdle`, pings idle connections past `keepaliveTime`, and warms
  /// connections up to `minIdle`. Holds one permit while tending so the pool's limit holds.
  void tend() {
    try {
      if (closed || !permits.tryAcquire()) {
        return;
      }
      try {
        long now = System.nanoTime();
        int maxChecks = Math.max(1, open.get());
        List<PooledConnection> keep = null;
        PooledConnection oldest;
        for (int i = 0; i < maxChecks && (oldest = idle.pollLast()) != null; i++) {
          // 1. Always retire connections whose maxLifetime has expired
          if (oldest.lifetimeNanos > 0 && now - oldest.createdNanos > oldest.lifetimeNanos) {
            retire(oldest);
            continue;
          }
          // 2. Evict idle connections past idleTimeout down to minIdle
          if (idleNanos > 0 && open.get() > minIdle && now - oldest.lastUsedNanos > idleNanos) {
            retire(oldest);
            continue;
          }
          // 3. Validate idle connections past keepaliveTime so stale sockets are recycled proactively
          if (keepaliveNanos > 0 && now - oldest.lastValidatedNanos >= keepaliveNanos) {
            boolean alive;
            try {
              alive = oldest.connection.isValid(VALIDATION_SECONDS);
            } catch (SQLException e) {
              alive = false;
            }
            if (!alive) {
              retire(oldest);
              continue;
            }
            oldest.lastValidatedNanos = now;
          }
          if (keep == null) {
            keep = new ArrayList<>();
          }
          keep.add(oldest);
        }
        if (keep != null) {
          // Re-insert preserved connections at the tail in original order (oldest stays at tail)
          for (int i = keep.size() - 1; i >= 0; i--) {
            idle.addLast(keep.get(i));
          }
        }
        while (!closed && open.get() < minIdle && (shared == null || shared.tryTake())) {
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
