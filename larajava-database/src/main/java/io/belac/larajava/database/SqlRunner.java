package io.belac.larajava.database;

import org.jspecify.annotations.Nullable;

/// Runs statements. SQL arrives with one `?` per argument (`DB.in` already expanded).
public interface SqlRunner {

  void query(String sql, @Nullable Object[] args, RowSink sink);

  ExecResult update(String sql, @Nullable Object[] args);

  /// Runs one or more statements with nothing bound.
  void script(String sql);
}
