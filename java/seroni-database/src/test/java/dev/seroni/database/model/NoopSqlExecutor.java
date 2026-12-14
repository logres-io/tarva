package dev.seroni.database.model;

import dev.seroni.database.ExecResult;
import dev.seroni.database.RowSink;
import dev.seroni.database.SqlExecutor;
import dev.seroni.database.SqlSession;
import org.jspecify.annotations.Nullable;

final class NoopSqlExecutor implements SqlExecutor {

  @Override
  public void query(String sql, @Nullable Object[] args, RowSink sink) {}

  @Override
  public ExecResult update(String sql, @Nullable Object[] args) {
    return new ExecResult(0, 0);
  }

  @Override
  public void script(String sql) {}

  @Override
  public SqlSession begin() {
    throw new UnsupportedOperationException();
  }

  @Override
  public boolean isClosed() {
    return false;
  }

  @Override
  public void close() {}
}
