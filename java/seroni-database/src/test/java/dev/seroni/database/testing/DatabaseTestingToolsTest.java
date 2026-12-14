package dev.seroni.database.testing;

import static dev.seroni.database.testing.DatabaseAssertions.assertDatabaseCount;
import static dev.seroni.database.testing.DatabaseAssertions.assertDatabaseEmpty;
import static dev.seroni.database.testing.DatabaseAssertions.assertDatabaseHas;
import static dev.seroni.database.testing.DatabaseAssertions.assertDatabaseHasCount;
import static dev.seroni.database.testing.DatabaseAssertions.assertMaxQueryCount;
import static dev.seroni.database.testing.DatabaseAssertions.assertQueryCount;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.seroni.database.DB;
import dev.seroni.database.TestDatabase;
import dev.seroni.database.Values;
import dev.seroni.database.migrations.Migration;
import dev.seroni.database.model.Author;
import dev.seroni.database.model.Models;
import dev.seroni.database.schema.Schema;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class DatabaseTestingToolsTest {

  private TestDatabase test;

  @BeforeEach
  void open() {
    test = TestDatabase.open();
  }

  @AfterEach
  void close() {
    test.close();
  }

  @Test
  void databaseTransactionsRollsBackWritesAndPropagatesTestExceptions() throws Exception {
    test.run(() -> {
      Schema.create("notes", t -> {
        t.id();
        t.string("title");
        t.string("tag");
      });

      DatabaseTransactions.run(() -> {
        DB.table("notes").insert(Values.of("title", "ephemeral", "tag", "work"));
        assertDatabaseHas("notes", Values.of("title", "ephemeral"));
        assertDatabaseHasCount("notes", Values.of("tag", "work"), 1);
      });

      // Rolled back automatically when the block exited.
      assertDatabaseEmpty("notes");

      String returned = DatabaseTransactions.call(() -> {
        DB.table("notes").insert(Values.of("title", "returned", "tag", "home"));
        return "ok";
      });
      assertThat(returned).isEqualTo("ok");
      assertDatabaseEmpty("notes");

      assertThatThrownBy(() -> DatabaseTransactions.run(() -> {
        DB.table("notes").insert(Values.of("title", "failing", "tag", "err"));
        throw new IllegalStateException("boom");
      })).isInstanceOf(IllegalStateException.class).hasMessage("boom");
      assertDatabaseEmpty("notes");
    });
  }

  @Test
  void refreshDatabaseMigratesOnceAndIsolatesEachRunInARollingBackTransaction() throws Exception {
    AtomicInteger migrationRuns = new AtomicInteger();
    Migration createAuthors = Migration.of("2026_01_01_create_authors", () -> {
      migrationRuns.incrementAndGet();
      Schema.create("authors", t -> {
        t.id();
        t.string("name");
      });
    });

    RefreshDatabase refresh = RefreshDatabase.of(List.of(createAuthors));

    test.run(() -> {
      refresh.run(() -> {
        DB.table("authors").insert(Values.of("name", "Ada"));
        assertDatabaseCount("authors", 1);
      });
      // First run migrated once and rolled back the insert.
      assertThat(migrationRuns.get()).isEqualTo(1);
      assertDatabaseEmpty("authors");

      refresh.run(() -> {
        DB.table("authors").insert(Values.of("name", "Grace"));
        assertDatabaseCount("authors", 1);
      });
      // Second run did NOT re-migrate and still rolled back its writes.
      assertThat(migrationRuns.get()).isEqualTo(1);
      assertDatabaseEmpty("authors");

      // reset() forces a fresh migration on the next run.
      refresh.reset();
      refresh.run(() -> assertDatabaseEmpty("authors"));
      assertThat(migrationRuns.get()).isEqualTo(2);
    });
  }

  @Test
  void assertQueryCountAndMaxQueryCountVerifyModelQueries() throws Exception {
    test.run(() -> {
      Schema.create("authors", t -> {
        t.id();
        t.string("pen_name");
      });
      DB.table("authors").insert(Values.of("pen_name", "Ada"));
      DB.table("authors").insert(Values.of("pen_name", "Grace"));

      List<Author> all = assertQueryCount(1, () -> Models.query(Author.class).get());
      assertThat(all).hasSize(2);

      assertMaxQueryCount(2, () -> {
        Models.query(Author.class).get();
        Models.query(Author.class).count();
      });

      assertThatThrownBy(() -> assertQueryCount(1, () -> {
        Models.query(Author.class).get();
        Models.query(Author.class).count();
      })).isInstanceOf(AssertionError.class).hasMessageContaining("Expected exactly 1");

      assertThatThrownBy(() -> assertMaxQueryCount(1, () -> {
        Models.query(Author.class).get();
        Models.query(Author.class).count();
      })).isInstanceOf(AssertionError.class).hasMessageContaining("Expected at most 1");
    });
  }
}
