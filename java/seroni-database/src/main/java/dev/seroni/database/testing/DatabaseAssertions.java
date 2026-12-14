package dev.seroni.database.testing;

import dev.seroni.database.DB;
import dev.seroni.database.TransactionBody;
import dev.seroni.database.Values;
import dev.seroni.database.model.Captured;
import dev.seroni.database.model.ModelMeta;
import dev.seroni.database.model.ModelQueryLog;
import dev.seroni.database.query.Query;
import java.util.concurrent.Callable;
import org.jspecify.annotations.Nullable;

/// Database and model assertions for tests (matching Laravel's `assertDatabaseHas`,
/// `assertDatabaseMissing`, `assertDatabaseCount`, `assertModelExists`, `assertSoftDeleted`).
///
/// Runs against the bound [DB#connection()].
public final class DatabaseAssertions {

  private DatabaseAssertions() {}

  /// Asserts that at least one row in `table` matches every column in `criteria`.
  public static void assertDatabaseHas(String table, Values criteria) {
    if (!matching(table, criteria).exists()) {
      throw new AssertionError(
          "Failed asserting that table '" + table + "' has a matching row for " + columnsOf(criteria));
    }
  }

  /// Asserts that no row in `table` matches `criteria`.
  public static void assertDatabaseMissing(String table, Values criteria) {
    if (matching(table, criteria).exists()) {
      throw new AssertionError(
          "Failed asserting that table '" + table + "' does not have a matching row for "
              + columnsOf(criteria));
    }
  }

  /// Asserts that `table` contains exactly `expected` rows.
  public static void assertDatabaseCount(String table, long expected) {
    long actual = DB.table(table).count();
    if (actual != expected) {
      throw new AssertionError(
          "Failed asserting that table '" + table + "' has " + expected + " rows; found " + actual);
    }
  }

  /// Asserts that `table` has zero rows.
  public static void assertDatabaseEmpty(String table) {
    assertDatabaseCount(table, 0);
  }

  /// Asserts that `table` contains exactly `expected` rows matching `criteria`.
  public static void assertDatabaseHasCount(String table, Values criteria, long expected) {
    long actual = matching(table, criteria).count();
    if (actual != expected) {
      throw new AssertionError(
          "Failed asserting that table '" + table + "' has " + expected
              + " matching rows for " + columnsOf(criteria) + "; found " + actual);
    }
  }

  /// Runs `body` and asserts that the model layer executed exactly `expected` SQL statements
  /// (useful for verifying eager loading and catching N+1 regressions).
  public static void assertQueryCount(int expected, TransactionBody body) throws Exception {
    assertQueryCount(expected, () -> {
      body.run();
      return null;
    });
  }

  /// Calls `body`, asserts that the model layer executed exactly `expected` SQL statements, and
  /// returns the result.
  public static <T extends @Nullable Object> T assertQueryCount(int expected, Callable<T> body)
      throws Exception {
    Captured<T> captured = ModelQueryLog.capture(body);
    int actual = captured.statements().size();
    if (actual != expected) {
      throw new AssertionError(
          "Expected exactly " + expected + " model queries, but executed " + actual
              + ": " + captured.statements());
    }
    return captured.result();
  }

  /// Runs `body` and asserts that the model layer executed at most `max` SQL statements.
  public static void assertMaxQueryCount(int max, TransactionBody body) throws Exception {
    assertMaxQueryCount(max, () -> {
      body.run();
      return null;
    });
  }

  /// Calls `body`, asserts that the model layer executed at most `max` SQL statements, and
  /// returns the result.
  public static <T extends @Nullable Object> T assertMaxQueryCount(int max, Callable<T> body)
      throws Exception {
    Captured<T> captured = ModelQueryLog.capture(body);
    int actual = captured.statements().size();
    if (actual > max) {
      throw new AssertionError(
          "Expected at most " + max + " model queries, but executed " + actual
              + ": " + captured.statements());
    }
    return captured.result();
  }

  /// Asserts that a row exists in the database for `model`'s primary key (including trashed rows
  /// for `@SoftDeletes` models; use [#assertNotSoftDeleted(Object)] to also assert active).
  public static <T> void assertModelExists(T model) {
    @SuppressWarnings("unchecked")
    ModelMeta<T> meta = (ModelMeta<T>) ModelMeta.of(model.getClass());
    Object key = meta.key(model);
    if (!DB.table(meta.table()).whereEq(meta.keyColumn(), key).exists()) {
      throw new AssertionError(
          "Failed asserting that " + meta.type().getSimpleName() + " [" + key + "] exists");
    }
  }

  /// Asserts that no row exists in the database for `model`'s primary key.
  public static <T> void assertModelMissing(T model) {
    @SuppressWarnings("unchecked")
    ModelMeta<T> meta = (ModelMeta<T>) ModelMeta.of(model.getClass());
    Object key = meta.key(model);
    if (DB.table(meta.table()).whereEq(meta.keyColumn(), key).exists()) {
      throw new AssertionError(
          "Failed asserting that " + meta.type().getSimpleName() + " [" + key + "] is missing");
    }
  }

  /// Asserts that `model` exists in the database and its soft-delete column is non-null.
  public static <T> void assertSoftDeleted(T model) {
    @SuppressWarnings("unchecked")
    ModelMeta<T> meta = (ModelMeta<T>) ModelMeta.of(model.getClass());
    String softDelete = meta.softDeleteColumn();
    if (softDelete == null) {
      throw new IllegalArgumentException(
          meta.type().getSimpleName() + " does not use @SoftDeletes");
    }
    Object key = meta.key(model);
    boolean softDeleted = DB.table(meta.table())
        .whereEq(meta.keyColumn(), key)
        .whereNotNull(softDelete)
        .exists();
    if (!softDeleted) {
      throw new AssertionError(
          "Failed asserting that " + meta.type().getSimpleName() + " [" + key + "] is soft-deleted");
    }
  }

  /// Asserts that `model` exists in the database and its soft-delete column is null.
  public static <T> void assertNotSoftDeleted(T model) {
    @SuppressWarnings("unchecked")
    ModelMeta<T> meta = (ModelMeta<T>) ModelMeta.of(model.getClass());
    String softDelete = meta.softDeleteColumn();
    if (softDelete == null) {
      throw new IllegalArgumentException(
          meta.type().getSimpleName() + " does not use @SoftDeletes");
    }
    Object key = meta.key(model);
    boolean active = DB.table(meta.table())
        .whereEq(meta.keyColumn(), key)
        .whereNull(softDelete)
        .exists();
    if (!active) {
      throw new AssertionError(
          "Failed asserting that " + meta.type().getSimpleName() + " [" + key
              + "] is not soft-deleted");
    }
  }

  /// Asserts that a matching row in `table` has `deleted_at IS NOT NULL`.
  public static void assertSoftDeleted(String table, Values criteria) {
    assertSoftDeleted(table, criteria, "deleted_at");
  }

  /// Asserts that a matching row in `table` has `<softDeleteColumn> IS NOT NULL`.
  public static void assertSoftDeleted(String table, Values criteria, String softDeleteColumn) {
    if (!matching(table, criteria).whereNotNull(softDeleteColumn).exists()) {
      throw new AssertionError(
          "Failed asserting that table '" + table + "' has a soft-deleted row for "
              + columnsOf(criteria));
    }
  }

  private static Query matching(String table, Values criteria) {
    Query q = DB.table(table);
    for (int i = 0; i < criteria.size(); i++) {
      q.whereEq(criteria.column(i), criteria.value(i));
    }
    return q;
  }

  private static String columnsOf(Values criteria) {
    StringBuilder sb = new StringBuilder("[");
    for (int i = 0; i < criteria.size(); i++) {
      if (i > 0) {
        sb.append(", ");
      }
      sb.append(criteria.column(i));
    }
    return sb.append(']').toString();
  }
}
