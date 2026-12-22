package dev.tarva.database;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import org.jspecify.annotations.Nullable;

/// One limit on open connections for many pools, such as one pool per tenant database.
///
/// Every database can always have `guaranteed` connections open, however busy the others are.
/// What is left of `total` is the overflow, which any database may use, first come, first served:
///
/// ```java
/// var limit = new SharedConnectionLimit(100, 4, 10); // 10 databases: 40 guaranteed, 60 shared
/// Database db = Database.open(config, threads, clock, limit);
/// ```
///
/// A guarantee is room, not open connections: a quiet database still closes its idle
/// connections, and the room it does not use is not lent out. An idle connection above its
/// database's guarantee is closed when another database needs the room.
///
/// `DatabaseConfig.maxConnections` still limits each pool on its own. A read replica's pool is
/// not counted, as it is normally another server.
public final class SharedConnectionLimit {

  /// A database that has waited this long takes the next overflow connection that is handed
  /// back, although that costs a reconnect. Before that, a busy pool may reuse its own.
  private static final long STARVING_NANOS = TimeUnit.MILLISECONDS.toNanos(100);

  private final ReentrantLock lock = new ReentrantLock();
  private final List<Member> members = new ArrayList<>();
  private final ArrayDeque<Waiter> waiters = new ArrayDeque<>();
  private final int guaranteed;
  private int total;
  private int databases;
  private int overflowUsed;

  /// Read without the lock, so that handing back a connection costs nothing when nobody waits.
  private volatile int waiting;

  /// True while a smaller limit is still to be reached. Read without the lock.
  private volatile boolean overLimit;

  /// `databases` is how many databases have the guarantee, whether or not they are open yet.
  public SharedConnectionLimit(int total, int guaranteed, int databases) {
    if (guaranteed < 1) {
      throw new IllegalArgumentException("guaranteed must be at least 1, not " + guaranteed);
    }
    check(total, guaranteed, databases);
    this.total = total;
    this.guaranteed = guaranteed;
    this.databases = databases;
  }

  /// Changes the limit while pools are open. When it shrinks, connections close as they are
  /// handed back.
  public void resize(int newTotal, int newDatabases) {
    lock.lock();
    try {
      int count = Math.max(newDatabases, members.size());
      check(newTotal, guaranteed, count);
      total = newTotal;
      databases = count;
      overLimit = overflowUsed > overflow();
      wakeAll();
    } finally {
      lock.unlock();
    }
  }

  private static void check(int total, int guaranteed, int databases) {
    if (databases < 0) {
      throw new IllegalArgumentException("databases must not be negative");
    }
    long needed = (long) guaranteed * databases;
    if (total < Math.max(1, needed)) {
      throw new IllegalArgumentException(
          "a shared limit of " + total + " connections cannot guarantee " + guaranteed + " to each of "
              + databases + " databases; it must be at least " + Math.max(1, needed));
    }
  }

  public int total() {
    lock.lock();
    try {
      return total;
    } finally {
      lock.unlock();
    }
  }

  public int guaranteed() {
    return guaranteed;
  }

  /// How many databases the guarantee is kept for.
  public int databases() {
    lock.lock();
    try {
      return databases;
    } finally {
      lock.unlock();
    }
  }

  /// How many connections are open, or being opened, in all the pools together.
  public int open() {
    lock.lock();
    try {
      int open = 0;
      for (Member member : members) {
        open += member.slots;
      }
      return open;
    } finally {
      lock.unlock();
    }
  }

  /// How many borrowers are waiting for room.
  public int waiting() {
    return waiting;
  }

  private int overflow() {
    return total - guaranteed * databases;
  }

  /// Adds a pool. One more pool than the limit was made for takes its guarantee from the overflow.
  Member join(ConnectionPool pool) {
    lock.lock();
    try {
      int count = Math.max(databases, members.size() + 1);
      check(total, guaranteed, count);
      databases = count;
      overLimit = overflowUsed > overflow();
      Member member = new Member(pool);
      members.add(member);
      return member;
    } finally {
      lock.unlock();
    }
  }

  private void wakeAll() {
    for (Waiter waiter : waiters) {
      waiter.ready.signal();
    }
  }

  private static final class Waiter {
    final Member member;
    final Condition ready;
    final long since = System.nanoTime();
    boolean granted;

    Waiter(Member member, Condition ready) {
      this.member = member;
      this.ready = ready;
    }
  }

  /// One pool's part of the limit. A slot is the right to have one connection open; the pool
  /// takes it before connecting and gives it back after closing.
  final class Member {

    private final ConnectionPool pool;
    private int slots;

    private Member(ConnectionPool pool) {
      this.pool = pool;
    }

    /// Takes a slot if there is room now.
    boolean tryTake() {
      lock.lock();
      try {
        return takeIfRoom();
      } finally {
        lock.unlock();
      }
    }

    /// Takes a slot, closing another pool's idle connection for it if need be. False when the
    /// caller should look for an idle connection of its own again, or when `deadline` passed.
    boolean takeOrWait(long deadline) throws InterruptedException {
      Reclaimed reclaimed = null;
      lock.lockInterruptibly();
      try {
        if (takeIfRoom()) {
          return true;
        }
        reclaimed = reclaim();
        if (reclaimed == null) {
          Waiter waiter = new Waiter(this, lock.newCondition());
          waiters.addLast(waiter);
          waiting = waiters.size();
          try {
            // From here a connection handed back sees `waiting` and signals, so an idle one
            // that arrived before that is the only one to look for.
            while (!waiter.granted && !pool.hasIdle() && !pool.isClosed()) {
              if (takeIfRoom()) {
                return true;
              }
              reclaimed = reclaim();
              if (reclaimed != null) {
                break;
              }
              long left = deadline - System.nanoTime();
              if (left <= 0) {
                return false;
              }
              waiter.ready.awaitNanos(Math.min(left, STARVING_NANOS));
            }
            if (waiter.granted) {
              return true;
            }
          } catch (InterruptedException e) {
            if (waiter.granted) {
              giveBack();
            }
            throw e;
          } finally {
            waiters.remove(waiter);
            waiting = waiters.size();
          }
        }
      } finally {
        lock.unlock();
      }
      if (reclaimed == null) {
        return false;
      }
      reclaimed.owner.closeReclaimed(reclaimed.connection);
      return true;
    }

    /// Gives a slot back, after its connection was closed.
    void give() {
      lock.lock();
      try {
        giveBack();
      } finally {
        lock.unlock();
      }
    }

    /// Whether a connection being handed back should be closed for another database's sake.
    boolean shouldYield() {
      if (waiting == 0 && !overLimit) {
        return false;
      }
      lock.lock();
      try {
        return slots > guaranteed && (overflowUsed > overflow() || starving() != null);
      } finally {
        lock.unlock();
      }
    }

    /// Gives a slot to the database that has waited longest, after its connection was closed.
    void yieldSlot() {
      lock.lock();
      try {
        Waiter waiter = starving();
        giveBack();
        if (waiter != null && waiter.member.takeIfRoom()) {
          waiter.granted = true;
          waiters.remove(waiter);
          waiting = waiters.size();
          waiter.ready.signal();
        }
      } finally {
        lock.unlock();
      }
    }

    /// Tells a waiter that this pool has an idle connection: one of its own borrowers, or
    /// else any other, which can take the connection's room.
    void idleArrived() {
      if (waiting == 0) {
        return;
      }
      lock.lock();
      try {
        Waiter first = null;
        for (Waiter waiter : waiters) {
          if (waiter.member == this) {
            waiter.ready.signal();
            return;
          }
          if (first == null) {
            first = waiter;
          }
        }
        if (first != null && slots > guaranteed) {
          first.ready.signal();
        }
      } finally {
        lock.unlock();
      }
    }

    /// Leaves the limit once the pool is closed. Slots still borrowed come back later.
    void leave() {
      lock.lock();
      try {
        members.remove(this);
        wakeAll();
      } finally {
        lock.unlock();
      }
    }

    private boolean takeIfRoom() {
      if (slots >= guaranteed) {
        if (overflowUsed >= overflow()) {
          return false;
        }
        overflowUsed++;
      }
      slots++;
      return true;
    }

    private void giveBack() {
      if (slots > guaranteed) {
        overflowUsed--;
        overLimit = overflowUsed > overflow();
      }
      slots--;
      Waiter next = waiters.peekFirst();
      if (next != null) {
        next.ready.signal();
      }
    }

    private @Nullable Waiter starving() {
      long now = System.nanoTime();
      for (Waiter waiter : waiters) {
        if (waiter.member != this && now - waiter.since >= STARVING_NANOS) {
          return waiter;
        }
      }
      return null;
    }

    /// Moves the slot of another pool's idle connection here. The caller closes the connection.
    private @Nullable Reclaimed reclaim() {
      if (overflowUsed > overflow()) {
        return null; // the limit shrank: that room is gone
      }
      for (Member other : members) {
        if (other != this && other.slots > guaranteed) {
          PooledConnection connection = other.pool.takeOldestIdle();
          if (connection != null) {
            other.slots--;
            slots++; // one overflow slot changes hands: the number in use stays the same
            return new Reclaimed(other.pool, connection);
          }
        }
      }
      return null;
    }
  }

  private static final class Reclaimed {
    final ConnectionPool owner;
    final PooledConnection connection;

    Reclaimed(ConnectionPool owner, PooledConnection connection) {
      this.owner = owner;
      this.connection = connection;
    }
  }
}
