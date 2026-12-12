package io.belac.larajava.database;

import io.belac.larajava.database.query.Query;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;

/// The bound [Database], as static calls, like Laravel's `DB::` facade and Go's `db.` package:
///
/// ```java
/// List<Post> posts = DB.select(Post.class, "select * from posts where user_id = ?", userId);
/// DB.transaction(() -> {
///   DB.exec("update accounts set balance = balance - ? where id = ?", amount, from);
///   DB.exec("update accounts set balance = balance + ? where id = ?", amount, to);
/// });
/// ```
///
/// Works inside a request, a command, a task or `Application.call`, once the app registers
/// `withServices(Database.KEY, Database::boot)`. See [Database] for the details of each call.
public final class DB {

  private DB() {}

  /// The bound database.
  public static Database connection() {
    return Database.KEY.get();
  }

  /// Starts a query on a table, as `DB::table` does: `DB.table("posts").whereEq("id", 1)`.
  public static Query table(String table) {
    return Query.table(Database.KEY.get(), table);
  }

  public static <T> List<T> select(Class<T> type, String sql, @Nullable Object... args) {
    return Database.KEY.get().select(type, sql, args);
  }

  public static <T extends @Nullable Object> List<T> select(
      RowMapper<T> mapper, String sql, @Nullable Object... args) {
    return Database.KEY.get().select(mapper, sql, args);
  }

  public static <T> T selectOne(Class<T> type, String sql, @Nullable Object... args) {
    return Database.KEY.get().selectOne(type, sql, args);
  }

  public static <T extends @Nullable Object> T selectOne(
      RowMapper<T> mapper, String sql, @Nullable Object... args) {
    return Database.KEY.get().selectOne(mapper, sql, args);
  }

  public static void selectEach(Consumer<Row> action, String sql, @Nullable Object... args) {
    Database.KEY.get().selectEach(action, sql, args);
  }

  public static ExecResult exec(String sql, @Nullable Object... args) {
    return Database.KEY.get().exec(sql, args);
  }

  public static void unprepared(String sql) {
    Database.KEY.get().unprepared(sql);
  }

  /// See [Database#transaction(TransactionBody)]. Tasks started inside it with `Tasks.all` do
  /// not join it; they use their own connections.
  public static void transaction(TransactionBody body) throws Exception {
    Database.KEY.get().transaction(body);
  }

  public static <T extends @Nullable Object> T transactionValue(Callable<T> body)
      throws Exception {
    return Database.KEY.get().transactionValue(body);
  }

  public static void transactionWithAttempts(int attempts, TransactionBody body)
      throws Exception {
    Database.KEY.get().transactionWithAttempts(attempts, body);
  }

  public static void afterCommit(Runnable hook) {
    Database.KEY.get().afterCommit(hook);
  }

  public static boolean inTransaction() {
    return Database.KEY.get().inTransaction();
  }

  /// A list for one `?`: `where id in (?)` with `DB.in(ids)`. Must not be empty.
  public static In in(Collection<?> values) {
    return In.of(values);
  }

  /// A raw SQL fragment with its own arguments, for the query builder:
  /// `Values.of("votes", DB.raw("votes + ?", 1))`. Never build the SQL from user input.
  public static Raw raw(String sql, @Nullable Object... args) {
    return Raw.of(sql, args);
  }
}
