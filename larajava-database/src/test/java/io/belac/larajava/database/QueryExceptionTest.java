package io.belac.larajava.database;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class QueryExceptionTest {

  private TestDatabase test;
  private Database db;

  @BeforeEach
  void open() {
    test = TestDatabase.open();
    db = test.db();
    db.unprepared("""
        create table users (id integer primary key, email text not null unique,
                            age integer check (age >= 0));
        create table posts (id integer primary key, user_id integer not null references users(id));
        """);
    db.exec("insert into users (id, email, age) values (?, ?, ?)", 1, "taylor@example.com", 30);
  }

  @AfterEach
  void close() {
    test.close();
  }

  @Test
  void classifiesAUniqueViolation() {
    QueryException e = catchThrowableOfType(QueryException.class,
        () -> db.exec("insert into users (email) values (?)", "taylor@example.com"));

    assertThat(e.failure()).isEqualTo(DatabaseFailure.UNIQUE_VIOLATION);
  }

  @Test
  void classifiesAForeignKeyViolation() {
    QueryException e = catchThrowableOfType(QueryException.class,
        () -> db.exec("insert into posts (user_id) values (?)", 999));

    assertThat(e.failure()).isEqualTo(DatabaseFailure.FOREIGN_KEY_VIOLATION);
  }

  @Test
  void classifiesACheckViolationAndOtherErrors() {
    QueryException check = catchThrowableOfType(QueryException.class,
        () -> db.exec("insert into users (email, age) values (?, ?)", "a@b.c", -1));
    QueryException other = catchThrowableOfType(QueryException.class,
        () -> db.select(Long.class, "select * from missing_table"));

    assertThat(check.failure()).isEqualTo(DatabaseFailure.CHECK_VIOLATION);
    assertThat(other.failure()).isEqualTo(DatabaseFailure.OTHER);
  }

  @Test
  void theMessageHasTheSqlButNotTheValues() {
    String sql = "insert into users (email) values (?)";
    QueryException e = catchThrowableOfType(QueryException.class,
        () -> db.exec(sql, "taylor@example.com"));

    assertThat(e.sql()).isEqualTo(sql);
    assertThat(e.getMessage()).contains(sql).doesNotContain("taylor@example.com");
    assertThat(e.getCause()).isNotNull();
  }

  @Test
  void onlyDeadlocksAndLockTimeoutsAreRetryable() {
    assertThat(DatabaseFailure.DEADLOCK.isRetryable()).isTrue();
    assertThat(DatabaseFailure.LOCK_TIMEOUT.isRetryable()).isTrue();
    assertThat(DatabaseFailure.UNIQUE_VIOLATION.isRetryable()).isFalse();
    assertThat(DatabaseFailure.CONNECTION_FAILURE.isRetryable()).isFalse();
  }
}
