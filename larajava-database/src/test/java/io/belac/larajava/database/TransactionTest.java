package io.belac.larajava.database;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.belac.larajava.foundation.Tasks;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class TransactionTest {

  private TestDatabase test;

  @BeforeEach
  void open() {
    test = TestDatabase.open();
    test.unprepared("create table items (id integer primary key, name text not null unique)");
  }

  @AfterEach
  void close() {
    test.close();
  }

  private static void insert(String name) {
    DB.exec("insert into items (name) values (?)", name);
  }

  private static List<String> names() {
    return DB.select(String.class, "select name from items order by id");
  }

  @Test
  void commitsWhenTheBodyReturns() throws Exception {
    test.run(() -> {
      DB.transaction(() -> {
        insert("a");
        assertThat(DB.inTransaction()).isTrue();
      });
      assertThat(DB.inTransaction()).isFalse();
      assertThat(names()).containsExactly("a");
    });
  }

  @Test
  void rollsBackAndRethrowsWhenTheBodyThrows() throws Exception {
    test.run(() -> {
      assertThatThrownBy(() -> DB.transaction(() -> {
        insert("a");
        throw new IllegalStateException("boom");
      })).isInstanceOf(IllegalStateException.class).hasMessage("boom");

      assertThat(names()).isEmpty();
    });
  }

  @Test
  void rollsBackOnACheckedExceptionToo() throws Exception {
    test.run(() -> {
      assertThatThrownBy(() -> DB.transaction(() -> {
        insert("a");
        throw new java.io.IOException("disk");
      })).isInstanceOf(java.io.IOException.class);

      assertThat(names()).isEmpty();
    });
  }

  @Test
  void returnsTheBodysValue() throws Exception {
    test.run(() -> {
      long id = DB.transactionValue(() -> DB.exec("insert into items (name) values ('x')").lastInsertId());

      assertThat(id).isEqualTo(1);
    });
  }

  @Test
  void aFailedNestedTransactionRollsBackOnlyItsSavepoint() throws Exception {
    test.run(() -> {
      DB.transaction(() -> {
        insert("outer");
        assertThatThrownBy(() -> DB.transaction(() -> {
          insert("inner");
          insert("outer"); // unique violation
        })).isInstanceOf(QueryException.class);
        DB.transaction(() -> insert("second inner"));
      });

      assertThat(names()).containsExactly("outer", "second inner");
    });
  }

  @Test
  void aFailedOuterTransactionUndoesCommittedSavepoints() throws Exception {
    test.run(() -> {
      assertThatThrownBy(() -> DB.transaction(() -> {
        DB.transaction(() -> insert("inner"));
        throw new IllegalStateException("outer fails");
      })).hasMessage("outer fails");

      assertThat(names()).isEmpty();
    });
  }

  @Test
  void afterCommitHooksRunInOrderAfterTheOutermostCommit() throws Exception {
    List<String> trail = new ArrayList<>();
    test.run(() -> {
      DB.transaction(() -> {
        DB.afterCommit(() -> trail.add("first, saw " + names().size()));
        DB.transaction(() -> {
          insert("a");
          DB.afterCommit(() -> trail.add("second"));
        });
        trail.add("body done");
      });
    });

    assertThat(trail).containsExactly("body done", "first, saw 1", "second");
  }

  @Test
  void afterCommitRunsImmediatelyOutsideATransaction() throws Exception {
    List<String> trail = new ArrayList<>();
    test.run(() -> {
      DB.afterCommit(() -> trail.add("hook"));
      trail.add("after");
    });

    assertThat(trail).containsExactly("hook", "after");
  }

  @Test
  void afterCommitHooksAreDroppedOnRollback() throws Exception {
    List<String> trail = new ArrayList<>();
    test.run(() -> {
      DB.transaction(() -> {
        DB.afterCommit(() -> trail.add("kept"));
        assertThatThrownBy(() -> DB.transaction(() -> {
          DB.afterCommit(() -> trail.add("dropped with savepoint"));
          throw new IllegalStateException("inner");
        })).hasMessage("inner");
      });
      assertThatThrownBy(() -> DB.transaction(() -> {
        DB.afterCommit(() -> trail.add("dropped with transaction"));
        throw new IllegalStateException("outer");
      })).hasMessage("outer");
    });

    assertThat(trail).containsExactly("kept");
  }

  @Test
  void aFailingHookIsLoggedAndDoesNotUndoTheCommit() throws Exception {
    List<String> trail = new ArrayList<>();
    test.run(() -> {
      DB.transaction(() -> {
        insert("a");
        DB.afterCommit(() -> {
          throw new IllegalStateException("hook fails");
        });
        DB.afterCommit(() -> trail.add("next hook runs"));
      });

      assertThat(names()).containsExactly("a");
    });
    assertThat(trail).containsExactly("next hook runs");
  }

  @Test
  void retriesOnDeadlockUpToTheAttempts() throws Exception {
    AtomicInteger runs = new AtomicInteger();
    test.run(() -> {
      DB.transactionWithAttempts(3, () -> {
        insert("try " + runs.incrementAndGet());
        if (runs.get() < 3) {
          throw new QueryException("update x", DatabaseFailure.DEADLOCK, null);
        }
      });

      assertThat(names()).containsExactly("try 3");
    });
    assertThat(runs).hasValue(3);
  }

  @Test
  void retriesOnLockTimeoutAndGivesUpAfterTheLastAttempt() throws Exception {
    AtomicInteger runs = new AtomicInteger();
    test.run(() -> assertThatThrownBy(() -> DB.transactionWithAttempts(2, () -> {
      runs.incrementAndGet();
      throw new QueryException("update x", DatabaseFailure.LOCK_TIMEOUT, null);
    })).isInstanceOf(QueryException.class));

    assertThat(runs).hasValue(2);
  }

  @Test
  void doesNotRetryOtherFailures() throws Exception {
    AtomicInteger runs = new AtomicInteger();
    test.run(() -> {
      insert("taken");
      assertThatThrownBy(() -> DB.transactionWithAttempts(5, () -> {
        runs.incrementAndGet();
        insert("taken");
      })).isInstanceOf(QueryException.class);
    });

    assertThat(runs).hasValue(1);
  }

  @Test
  void tasksStartedInsideATransactionUseTheirOwnConnections() throws Exception {
    test.run(() -> DB.transaction(() -> {
      insert("uncommitted");
      List<Object> seen = Tasks.all(
          () -> DB.inTransaction(),
          () -> DB.selectOne(Long.class, "select count(*) from items"));

      assertThat(seen).containsExactly(false, 0L);
      assertThat(DB.selectOne(Long.class, "select count(*) from items")).isEqualTo(1L);
    }));
  }
}
