package dev.seroni.database.testing;

import dev.seroni.database.DB;
import dev.seroni.database.Database;
import dev.seroni.database.TransactionBody;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;

/// Wraps a test body in a database transaction that always rolls back when the body finishes
/// (matching Laravel's `DatabaseTransactions` trait).
///
/// Any exception thrown by the test body still rolls back the transaction and propagates normally.
/// Nested transactions inside the body use savepoints as usual.
public final class DatabaseTransactions {

  private DatabaseTransactions() {}

  /// Runs `body` inside a transaction on the bound [DB#connection()] and always rolls back.
  public static void run(TransactionBody body) throws Exception {
    run(DB.connection(), body);
  }

  /// Runs `body` inside a transaction on `db` and always rolls back.
  public static void run(Database db, TransactionBody body) throws Exception {
    try {
      db.transaction(() -> {
        body.run();
        throw RollbackSentinelException.INSTANCE;
      });
    } catch (RollbackSentinelException ignored) {
      // Expected rollback sentinel: test body completed normally and its writes were rolled back.
    }
  }

  /// Calls `body` inside a transaction on the bound [DB#connection()], always rolls back, and
  /// returns the value produced by `body`.
  public static <T extends @Nullable Object> T call(Callable<T> body) throws Exception {
    return call(DB.connection(), body);
  }

  /// Calls `body` inside a transaction on `db`, always rolls back, and returns the value
  /// produced by `body`.
  public static <T extends @Nullable Object> T call(Database db, Callable<T> body)
      throws Exception {
    AtomicReference<@Nullable T> holder = new AtomicReference<>();
    try {
      db.transaction(() -> {
        holder.set(body.call());
        throw RollbackSentinelException.INSTANCE;
      });
    } catch (RollbackSentinelException ignored) {
      // Expected rollback sentinel.
    }
    return holder.get();
  }
}
