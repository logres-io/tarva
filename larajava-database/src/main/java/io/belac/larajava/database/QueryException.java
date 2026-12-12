package io.belac.larajava.database;

import java.sql.SQLException;
import org.jspecify.annotations.Nullable;

/// A statement failed. The message names the failure and the SQL, never the bound values; the
/// driver's own error is the cause (and may quote values, depending on the driver).
public final class QueryException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  private final String sql;
  private final DatabaseFailure failure;

  public QueryException(String sql, DatabaseFailure failure, @Nullable Throwable cause) {
    super(message(sql, failure, cause), cause);
    this.sql = sql;
    this.failure = failure;
  }

  static QueryException of(String sql, SQLException e, Dialect dialect) {
    return new QueryException(sql, DatabaseFailure.classify(e, dialect), e);
  }

  private static String message(String sql, DatabaseFailure failure, @Nullable Throwable cause) {
    StringBuilder sb = new StringBuilder(sql.length() + 48).append("query failed (").append(failure);
    if (cause instanceof SQLException e) {
      if (e.getSQLState() != null) {
        sb.append(", SQLSTATE ").append(e.getSQLState());
      }
      if (e.getErrorCode() != 0) {
        sb.append(", code ").append(e.getErrorCode());
      }
    }
    return sb.append("): ").append(sql).toString();
  }

  /// The statement as sent, with `?` placeholders.
  public String sql() {
    return sql;
  }

  public DatabaseFailure failure() {
    return failure;
  }
}
