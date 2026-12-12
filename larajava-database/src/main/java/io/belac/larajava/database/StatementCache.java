package io.belac.larajava.database;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import org.jspecify.annotations.Nullable;

/// Tracks one [ConnectionStatements] LRU cache per physical JDBC connection and invalidates
/// cached statements across the pool whenever DDL or a multi-statement script runs.
final class StatementCache {

  static final int DEFAULT_CAPACITY = 256;
  static final int MAX_SQL_LENGTH = 2048;

  private final int capacity;
  private final ConcurrentHashMap<Connection, ConnectionStatements> perConnection =
      new ConcurrentHashMap<>();
  private final AtomicLong epoch = new AtomicLong();

  StatementCache(int capacity) {
    this.capacity = capacity;
  }

  int capacity() {
    return capacity;
  }

  long epoch() {
    return epoch.get();
  }

  /// Marks every cached statement stale so connections close and re-prepare them on next use.
  void invalidateAll() {
    epoch.incrementAndGet();
  }

  @Nullable ConnectionStatements statementsFor(Connection c) {
    if (capacity <= 0) {
      return null;
    }
    Connection physical = unwrap(c);
    ConnectionStatements existing = perConnection.get(physical);
    if (existing != null) {
      return existing;
    }
    purgeClosed();
    ConnectionStatements created = new ConnectionStatements(physical, capacity, epoch.get());
    ConnectionStatements raced = perConnection.putIfAbsent(physical, created);
    return raced != null ? raced : created;
  }

  void evict(Connection c) {
    ConnectionStatements removed = perConnection.remove(unwrap(c));
    if (removed != null) {
      removed.closeAll();
    }
  }

  void closeAll() {
    Iterator<Map.Entry<Connection, ConnectionStatements>> it = perConnection.entrySet().iterator();
    while (it.hasNext()) {
      Map.Entry<Connection, ConnectionStatements> entry = it.next();
      it.remove();
      entry.getValue().closeAll();
    }
  }

  int cachedCount() {
    int total = 0;
    for (ConnectionStatements cs : perConnection.values()) {
      total += cs.size();
    }
    return total;
  }

  long hits() {
    long total = 0;
    for (ConnectionStatements cs : perConnection.values()) {
      total += cs.hits();
    }
    return total;
  }

  long misses() {
    long total = 0;
    for (ConnectionStatements cs : perConnection.values()) {
      total += cs.misses();
    }
    return total;
  }

  /// Only cache reasonably sized single DML statements (`select`, `insert`, `update`, `delete`,
  /// `replace`, `with`), never DDL or very long dynamic queries (such as huge `IN (...)` lists).
  static boolean isCacheable(String sql) {
    if (sql.isEmpty() || sql.length() > MAX_SQL_LENGTH) {
      return false;
    }
    int start = skipWhitespace(sql);
    return startsWithKeyword(sql, start, "select")
        || startsWithKeyword(sql, start, "insert")
        || startsWithKeyword(sql, start, "update")
        || startsWithKeyword(sql, start, "delete")
        || startsWithKeyword(sql, start, "replace")
        || startsWithKeyword(sql, start, "with");
  }

  /// Whether `sql` could change the database schema (DDL, pragmas, or multi-statement scripts).
  /// Transaction control (`begin`, `commit`, `rollback`, `savepoint`, `release`) and single DML
  /// statements do not change schema and must not flush the statement cache.
  static boolean mayChangeSchema(String sql) {
    if (hasMultipleStatements(sql)) {
      return true;
    }
    int start = skipWhitespace(sql);
    if (start >= sql.length()) {
      return false;
    }
    return !(startsWithKeyword(sql, start, "select")
        || startsWithKeyword(sql, start, "insert")
        || startsWithKeyword(sql, start, "update")
        || startsWithKeyword(sql, start, "delete")
        || startsWithKeyword(sql, start, "replace")
        || startsWithKeyword(sql, start, "with")
        || startsWithKeyword(sql, start, "begin")
        || startsWithKeyword(sql, start, "commit")
        || startsWithKeyword(sql, start, "rollback")
        || startsWithKeyword(sql, start, "savepoint")
        || startsWithKeyword(sql, start, "release"));
  }

  private void purgeClosed() {
    Iterator<Map.Entry<Connection, ConnectionStatements>> it = perConnection.entrySet().iterator();
    while (it.hasNext()) {
      Map.Entry<Connection, ConnectionStatements> entry = it.next();
      if (isClosedQuietly(entry.getKey())) {
        it.remove();
        entry.getValue().closeAll();
      }
    }
  }

  private static boolean isClosedQuietly(Connection c) {
    try {
      return c.isClosed();
    } catch (SQLException e) {
      return true;
    }
  }

  private static Connection unwrap(Connection c) {
    try {
      return c.unwrap(Connection.class);
    } catch (SQLException e) {
      return c;
    }
  }

  private static int skipWhitespace(String sql) {
    int i = 0;
    int len = sql.length();
    while (i < len && Character.isWhitespace(sql.charAt(i))) {
      i++;
    }
    return i;
  }

  private static boolean startsWithKeyword(String sql, int start, String keyword) {
    int klen = keyword.length();
    if (!sql.regionMatches(true, start, keyword, 0, klen)) {
      return false;
    }
    int next = start + klen;
    if (next >= sql.length()) {
      return true;
    }
    char c = sql.charAt(next);
    return Character.isWhitespace(c) || c == '(' || c == ';';
  }

  private static boolean hasMultipleStatements(String sql) {
    int semi = sql.indexOf(';');
    if (semi < 0) {
      return false;
    }
    for (int i = semi + 1; i < sql.length(); i++) {
      if (!Character.isWhitespace(sql.charAt(i))) {
        return true;
      }
    }
    return false;
  }
}
