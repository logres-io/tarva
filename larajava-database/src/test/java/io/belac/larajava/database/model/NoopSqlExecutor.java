package io.belac.larajava.database.model;

import io.belac.larajava.database.ExecResult;
import io.belac.larajava.database.RowSink;
import io.belac.larajava.database.SqlExecutor;
import io.belac.larajava.database.SqlSession;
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
