package dev.tarva.database.model;

import dev.tarva.database.ExecResult;
import dev.tarva.database.RowSink;
import dev.tarva.database.SqlExecutor;
import dev.tarva.database.SqlSession;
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
