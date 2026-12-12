package io.belac.larajava.database;

import java.sql.SQLException;
import java.sql.SQLNonTransientConnectionException;
import java.sql.SQLTransientConnectionException;

/// Why a statement failed, as far as callers need to know.
public enum DatabaseFailure {
  UNIQUE_VIOLATION,
  FOREIGN_KEY_VIOLATION,
  CHECK_VIOLATION,
  DEADLOCK,
  LOCK_TIMEOUT,
  CONNECTION_FAILURE,
  OTHER;

  /// Whether retrying the whole transaction may succeed.
  public boolean isRetryable() {
    return this == DEADLOCK || this == LOCK_TIMEOUT;
  }

  /// Classifies a driver error from its SQLState and vendor code.
  static DatabaseFailure classify(SQLException e, Dialect dialect) {
    if (e instanceof SQLTransientConnectionException
        || e instanceof SQLNonTransientConnectionException) {
      return CONNECTION_FAILURE;
    }
    if (dialect == Dialect.SQLITE) {
      return sqlite(e);
    }
    return classifySqlState(e.getSQLState(), e.getErrorCode(), dialect);
  }

  /// Classifies a server-reported SQLSTATE and optional vendor error code (shared by JDBC and
  /// non-JDBC SQL backends such as Vert.x).
  public static DatabaseFailure classifySqlState(
      @org.jspecify.annotations.Nullable String state, int code, Dialect dialect) {
    if (dialect == Dialect.MYSQL || dialect == Dialect.MARIADB) {
      switch (code) {
        case 1062, 1586 -> {
          return UNIQUE_VIOLATION;
        }
        case 1216, 1217, 1451, 1452 -> {
          return FOREIGN_KEY_VIOLATION;
        }
        case 3819, 4025 -> {
          return CHECK_VIOLATION;
        }
        case 1213 -> {
          return DEADLOCK;
        }
        case 1205 -> {
          return LOCK_TIMEOUT;
        }
        default -> {}
      }
    }
    if (state == null) {
      return OTHER;
    }
    return switch (state) {
      case "23505" -> UNIQUE_VIOLATION;
      case "23503" -> FOREIGN_KEY_VIOLATION;
      case "23514" -> CHECK_VIOLATION;
      case "40001", "40P01" -> DEADLOCK;
      case "55P03" -> LOCK_TIMEOUT;
      default -> state.startsWith("08") ? CONNECTION_FAILURE : OTHER;
    };
  }

  /// sqlite-jdbc reports the primary result code as the vendor code and names the extended
  /// code at the start of the message, as in `[SQLITE_CONSTRAINT_UNIQUE] …`.
  private static DatabaseFailure sqlite(SQLException e) {
    int primary = e.getErrorCode() & 0xff;
    if (primary == 5 || primary == 6) { // SQLITE_BUSY, SQLITE_LOCKED
      return LOCK_TIMEOUT;
    }
    if (primary != 19) { // SQLITE_CONSTRAINT
      return primary == 14 ? CONNECTION_FAILURE : OTHER; // SQLITE_CANTOPEN
    }
    String message = e.getMessage();
    if (message == null) {
      return OTHER;
    }
    if (message.startsWith("[SQLITE_CONSTRAINT_UNIQUE]")
        || message.startsWith("[SQLITE_CONSTRAINT_PRIMARYKEY]")) {
      return UNIQUE_VIOLATION;
    }
    // A RESTRICT action is enforced by an internal trigger, so SQLite reports it as
    // SQLITE_CONSTRAINT_TRIGGER with the foreign-key text in the message.
    if (message.startsWith("[SQLITE_CONSTRAINT_FOREIGNKEY]")
        || (message.startsWith("[SQLITE_CONSTRAINT_TRIGGER]")
            && message.contains("FOREIGN KEY constraint failed"))) {
      return FOREIGN_KEY_VIOLATION;
    }
    if (message.startsWith("[SQLITE_CONSTRAINT_CHECK]")) {
      return CHECK_VIOLATION;
    }
    return OTHER;
  }
}
