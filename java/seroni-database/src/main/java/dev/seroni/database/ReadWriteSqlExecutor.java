package dev.seroni.database;

import dev.seroni.http.Middleware;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jspecify.annotations.Nullable;

/// [SqlExecutor] splitting read queries onto a replica and writes/transactions onto the primary.
///
/// When `sticky` is enabled, any write within a sticky scope (such as an HTTP request wrapped in
/// [#stickyMiddleware()] or [DB#withStickyScope]) pins subsequent reads in that scope to the
/// primary for read-after-write consistency.
public final class ReadWriteSqlExecutor implements SqlExecutor {

  private static final ScopedValue<AtomicBoolean> STICKY_WRITTEN = ScopedValue.newInstance();

  private final SqlExecutor write;
  private final SqlExecutor read;
  private final boolean sticky;

  public ReadWriteSqlExecutor(SqlExecutor write, SqlExecutor read, boolean sticky) {
    this.write = write;
    this.read = read;
    this.sticky = sticky;
  }

  /// Runs `body` inside a sticky read-after-write scope.
  public static <T extends @Nullable Object> T callInStickyScope(Callable<T> body) throws Exception {
    return ScopedValue.where(STICKY_WRITTEN, new AtomicBoolean(false)).call(body::call);
  }

  /// Runs `body` inside a sticky read-after-write scope.
  public static void runInStickyScope(Runnable body) {
    ScopedValue.where(STICKY_WRITTEN, new AtomicBoolean(false)).run(body);
  }

  /// HTTP middleware binding a per-request sticky scope for `DB_STICKY=true`.
  public static Middleware stickyMiddleware() {
    return (request, next) -> ScopedValue.where(STICKY_WRITTEN, new AtomicBoolean(false))
        .call(() -> next.handle(request));
  }

  private boolean usePrimaryForRead() {
    return sticky && STICKY_WRITTEN.isBound() && STICKY_WRITTEN.get().get();
  }

  private void markWritten() {
    if (sticky && STICKY_WRITTEN.isBound()) {
      STICKY_WRITTEN.get().set(true);
    }
  }

  @Override
  public void query(String sql, @Nullable Object[] args, RowSink sink) {
    if (usePrimaryForRead()) {
      write.query(sql, args, sink);
    } else {
      read.query(sql, args, sink);
    }
  }

  @Override
  public ExecResult update(String sql, @Nullable Object[] args) {
    markWritten();
    return write.update(sql, args);
  }

  @Override
  public void script(String sql) {
    markWritten();
    write.script(sql);
  }

  @Override
  public SqlSession begin() {
    markWritten();
    return write.begin();
  }

  @Override
  public @Nullable PoolStats poolStats() {
    return write.poolStats();
  }

  /// Live pool metrics for the read-replica pool, or `null` when unavailable.
  public @Nullable PoolStats readPoolStats() {
    return read.poolStats();
  }

  @Override
  public boolean isClosed() {
    return write.isClosed() || read.isClosed();
  }

  @Override
  public void close() {
    try {
      read.close();
    } finally {
      write.close();
    }
  }
}
