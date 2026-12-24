package dev.tarva.database;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.Proxy;
import java.time.InstantSource;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/// A single statement that the database undoes to end a deadlock runs again.
final class DeadlockRetryTest {

  private final AtomicInteger runs = new AtomicInteger();

  @Test
  void runsASingleChangeAgain() {
    ExecResult result = failing(3).exec("delete from cache where expires_at_ms <= ?", 5);
    assertThat(result.rowsAffected()).isEqualTo(1);
    assertThat(runs).hasValue(4);
  }

  @Test
  void givesUpAfterFiveTimes() {
    Database db = failing(100);
    assertThatThrownBy(() -> db.exec("update jobs set attempts = 1"))
        .isInstanceOf(QueryException.class);
    assertThat(runs).hasValue(5);
  }

  @Test
  void runsOtherStatementsOnce() {
    Database db = failing(1);
    // A procedure may have committed some of its work already.
    assertThatThrownBy(() -> db.exec("call settle_accounts()")).isInstanceOf(QueryException.class);
    assertThat(runs).hasValue(1);
  }

  /// A database whose first `failures` statements end in a deadlock.
  private Database failing(int failures) {
    SqlExecutor executor =
        (SqlExecutor)
            Proxy.newProxyInstance(
                SqlExecutor.class.getClassLoader(),
                new Class<?>[] {SqlExecutor.class},
                (_, method, args) -> {
                  if (!method.getName().equals("update")) {
                    throw new UnsupportedOperationException(method.getName());
                  }
                  if (runs.incrementAndGet() <= failures) {
                    throw new QueryException((String) args[0], DatabaseFailure.DEADLOCK, null);
                  }
                  return new ExecResult(1, 0);
                });
    return Database.open(executor, Dialect.MYSQL, InstantSource.system());
  }
}
