package io.belac.larajava.database;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/// Statements on a JDBC connection: binding, reading, timing, logging and error translation.
/// Shared by the pool ([JdbcExecutor]) and transactions ([JdbcSession]).
final class Jdbc {

  private final Dialect dialect;
  private final String name;
  private final @Nullable StatementCache cache;

  Jdbc(Dialect dialect, @Nullable StatementCache cache) {
    this.dialect = dialect;
    this.name = dialect.name().toLowerCase(Locale.ROOT);
    this.cache = cache;
  }

  Dialect dialect() {
    return dialect;
  }

  void query(Connection c, String sql, @Nullable Object[] args, RowSink sink) {
    long started = QueryLog.started();
    ConnectionStatements statements =
        cache != null && StatementCache.isCacheable(sql) ? cache.statementsFor(c) : null;
    StatementSlot slot = null;
    PreparedStatement ps = null;
    boolean ok = false;
    try {
      if (statements != null) {
        slot = statements.borrow(sql, cache.epoch());
      }
      ps = slot != null ? slot.statement : c.prepareStatement(sql);
      bind(ps, args);
      try (ResultSet rs = ps.executeQuery()) {
        if (rs.next()) {
          JdbcRow row = new JdbcRow(rs, sql, dialect);
          while (sink.accept(row) && rs.next()) {
            // the sink reads the row
          }
        }
      }
      ok = true;
    } catch (SQLException e) {
      throw QueryException.of(sql, e, dialect);
    } finally {
      release(statements, slot, ps, ok);
      QueryLog.ran(sql, started, name);
    }
  }

  ExecResult update(Connection c, String sql, @Nullable Object[] args) {
    long started = QueryLog.started();
    boolean keys = dialect != Dialect.POSTGRES && isInsert(sql);
    boolean cacheable = cache != null && StatementCache.isCacheable(sql);
    ConnectionStatements statements = cacheable ? cache.statementsFor(c) : null;
    StatementSlot slot = null;
    PreparedStatement ps = null;
    boolean ok = false;
    try {
      if (statements != null) {
        slot = statements.borrow(sql, cache.epoch());
      }
      if (slot != null) {
        ps = slot.statement;
      } else {
        ps = keys
            ? c.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)
            : c.prepareStatement(sql);
      }
      bind(ps, args);
      long rows = ps.executeUpdate();
      long id = 0;
      if (keys && rows > 0) {
        try (ResultSet generated = ps.getGeneratedKeys()) {
          if (generated.next()) {
            id = generated.getLong(1);
          }
        }
      }
      ok = true;
      return new ExecResult(rows, id);
    } catch (SQLException e) {
      throw QueryException.of(sql, e, dialect);
    } finally {
      release(statements, slot, ps, ok);
      if (cache != null && !cacheable && StatementCache.mayChangeSchema(sql)) {
        cache.invalidateAll();
      }
      QueryLog.ran(sql, started, name);
    }
  }

  void script(Connection c, String sql) {
    long started = QueryLog.started();
    try (Statement s = c.createStatement()) {
      if (dialect == Dialect.SQLITE) {
        s.executeUpdate(sql); // sqlite-jdbc runs every statement only through executeUpdate
      } else {
        s.execute(sql);
      }
    } catch (SQLException e) {
      throw QueryException.of(sql, e, dialect);
    } finally {
      if (cache != null && StatementCache.mayChangeSchema(sql)) {
        cache.invalidateAll();
      }
      QueryLog.ran(sql, started, name);
    }
  }

  private void release(
      @Nullable ConnectionStatements statements,
      @Nullable StatementSlot slot,
      @Nullable PreparedStatement ps,
      boolean ok) {
    if (slot != null && statements != null && cache != null) {
      statements.release(slot, ok, cache.epoch());
    } else if (ps != null) {
      try {
        ps.close();
      } catch (SQLException ignored) {
        // Closing a transient statement after execution or error.
      }
    }
  }

  /// Logs a statement the driver ran for us, such as a JDBC commit.
  void ran(String sql, long started) {
    QueryLog.ran(sql, started, name);
  }

  private static boolean isInsert(String sql) {
    int i = 0;
    while (i < sql.length() && Character.isWhitespace(sql.charAt(i))) {
      i++;
    }
    return sql.regionMatches(true, i, "insert", 0, 6) || sql.regionMatches(true, i, "replace", 0, 7);
  }

  private void bind(PreparedStatement ps, @Nullable Object[] args) throws SQLException {
    for (int i = 0; i < args.length; i++) {
      bind(ps, i + 1, args[i]);
    }
  }

  private void bind(PreparedStatement ps, int i, @Nullable Object value) throws SQLException {
    boolean sqlite = dialect == Dialect.SQLITE;
    switch (value) {
      case null -> ps.setNull(i, Types.NULL);
      case String s -> ps.setString(i, s);
      case Integer n -> ps.setInt(i, n);
      case Long n -> ps.setLong(i, n);
      case Short n -> ps.setShort(i, n);
      case Byte n -> ps.setByte(i, n);
      case Double n -> ps.setDouble(i, n);
      case Float n -> ps.setFloat(i, n);
      case BigDecimal n -> ps.setBigDecimal(i, n);
      case BigInteger n -> ps.setBigDecimal(i, new BigDecimal(n));
      case Number n -> ps.setBigDecimal(i, new BigDecimal(n.toString()));
      case Boolean b -> ps.setBoolean(i, b);
      case Instant t -> {
        if (sqlite) {
          ps.setString(i, Temporals.format(t));
        } else {
          ps.setObject(i, LocalDateTime.ofInstant(t.truncatedTo(ChronoUnit.MICROS), ZoneOffset.UTC));
        }
      }
      case LocalDateTime t -> {
        if (sqlite) {
          ps.setString(i, Temporals.format(t));
        } else {
          ps.setObject(i, t);
        }
      }
      case LocalDate t -> {
        if (sqlite) {
          ps.setString(i, t.toString());
        } else {
          ps.setObject(i, t);
        }
      }
      case LocalTime t -> {
        if (sqlite) {
          ps.setString(i, Temporals.format(t));
        } else {
          ps.setObject(i, t);
        }
      }
      case UUID u -> {
        if (dialect == Dialect.POSTGRES) {
          ps.setObject(i, u);
        } else {
          ps.setString(i, u.toString());
        }
      }
      case byte[] b -> ps.setBytes(i, b);
      case long[] a -> ps.setObject(i, a); // PostgreSQL only: `= any(?::bigint[])`
      case Enum<?> e -> ps.setString(i, e.name());
      default -> throw new IllegalArgumentException(
          "cannot bind a " + value.getClass().getName() + " (argument " + i + "): bind a String, "
              + "Number, Boolean, Instant, LocalDate, LocalDateTime, LocalTime, UUID, byte[], "
              + "enum, null or DB.in(collection)");
    }
  }
}
