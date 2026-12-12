package io.belac.larajava.database;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// Per-connection LRU cache of prepared statements for JDBC drivers that do not cache statements
/// themselves (SQLite).
///
/// Only one thread holds a pooled connection at a time, so borrows and releases run uncontended;
/// synchronization guards against a concurrent pool shutdown closing the connection's cached
/// statements.
final class ConnectionStatements {

  private final Connection physical;
  private final int capacity;
  private final LinkedHashMap<String, StatementSlot> entries;
  private long seenEpoch;
  private boolean closed;
  private long hits;
  private long misses;

  ConnectionStatements(Connection physical, int capacity, long epoch) {
    this.physical = physical;
    this.capacity = capacity;
    this.entries = new LinkedHashMap<>(Math.min(capacity, 32), 0.75f, true);
    this.seenEpoch = epoch;
  }

  synchronized @Nullable StatementSlot borrow(String sql, long currentEpoch) throws SQLException {
    if (closed) {
      return null;
    }
    if (seenEpoch != currentEpoch) {
      evictIdle();
      seenEpoch = currentEpoch;
    }
    StatementSlot existing = entries.get(sql);
    if (existing != null) {
      if (existing.inUse) {
        // Re-entrant execution of the same SQL on the same connection (e.g. inside selectEach
        // within a transaction): let the caller prepare a transient statement instead of
        // clobbering the active ResultSet.
        misses++;
        return null;
      }
      existing.inUse = true;
      hits++;
      return existing;
    }
    misses++;
    PreparedStatement ps = physical.prepareStatement(sql);
    StatementSlot slot = new StatementSlot(sql, ps, currentEpoch, true);
    entries.put(sql, slot);
    evictOverflow();
    return slot;
  }

  synchronized void release(StatementSlot slot, boolean ok, long currentEpoch) {
    if (closed || !ok || slot.epoch != currentEpoch) {
      removeIfSame(slot);
      closeQuietly(slot.statement);
      return;
    }
    try {
      slot.statement.clearParameters();
    } catch (SQLException e) {
      removeIfSame(slot);
      closeQuietly(slot.statement);
      return;
    }
    slot.inUse = false;
  }

  synchronized void closeAll() {
    closed = true;
    for (StatementSlot slot : entries.values()) {
      closeQuietly(slot.statement);
    }
    entries.clear();
  }

  synchronized int size() {
    return entries.size();
  }

  synchronized long hits() {
    return hits;
  }

  synchronized long misses() {
    return misses;
  }

  private void evictIdle() {
    Iterator<Map.Entry<String, StatementSlot>> it = entries.entrySet().iterator();
    while (it.hasNext()) {
      StatementSlot slot = it.next().getValue();
      if (!slot.inUse) {
        it.remove();
        closeQuietly(slot.statement);
      }
    }
  }

  private void evictOverflow() {
    if (entries.size() <= capacity) {
      return;
    }
    Iterator<Map.Entry<String, StatementSlot>> it = entries.entrySet().iterator();
    while (entries.size() > capacity && it.hasNext()) {
      StatementSlot candidate = it.next().getValue();
      if (!candidate.inUse) {
        it.remove();
        closeQuietly(candidate.statement);
      }
    }
  }

  private void removeIfSame(StatementSlot slot) {
    StatementSlot current = entries.get(slot.sql);
    if (current == slot) {
      entries.remove(slot.sql);
    }
  }

  private static void closeQuietly(PreparedStatement ps) {
    try {
      ps.close();
    } catch (SQLException ignored) {
      // Closing during eviction or shutdown; nothing useful to report.
    }
  }
}
