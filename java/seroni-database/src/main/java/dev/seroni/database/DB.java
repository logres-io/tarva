package dev.seroni.database;

import dev.seroni.database.query.Query;
import dev.seroni.http.Middleware;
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

  private static final ScopedValue<Database> SCOPED = ScopedValue.newInstance();

  private DB() {}

  /// The active database: the scoped connection from [#using], else the default bound database.
  public static Database connection() {
    if (SCOPED.isBound()) {
      return SCOPED.get();
    }
    if (Database.KEY.isBound()) {
      return Database.KEY.get();
    }
    return DatabaseManager.KEY.get().connection();
  }

  /// The named database connection registered in [DatabaseManager#KEY] (or the default database
  /// when `name` is `"default"`).
  public static Database connection(String name) {
    if (DatabaseManager.KEY.isBound()) {
      return DatabaseManager.KEY.get().connection(name);
    }
    if (DatabaseManager.DEFAULT_NAME.equals(name) && Database.KEY.isBound()) {
      return Database.KEY.get();
    }
    throw new IllegalStateException(
        "DatabaseManager is not bound: register DatabaseManager.KEY to use named connection '"
            + name + "'");
  }

  /// Runs `body` with the named database connection active for every `DB.*` and `Models.*` call.
  public static <T extends @Nullable Object> T using(String name, Callable<T> body)
      throws Exception {
    return using(connection(name), body);
  }

  /// Runs `body` with the named database connection active for every `DB.*` and `Models.*` call.
  public static void using(String name, Runnable body) {
    using(connection(name), body);
  }

  /// Runs `body` with `database` active for every `DB.*` and `Models.*` call.
  public static <T extends @Nullable Object> T using(Database database, Callable<T> body)
      throws Exception {
    return ScopedValue.where(SCOPED, database).call(body::call);
  }

  /// Runs `body` with `database` active for every `DB.*` and `Models.*` call.
  public static void using(Database database, Runnable body) {
    ScopedValue.where(SCOPED, database).run(body);
  }

  /// Runs `body` in a sticky read-after-write scope for read-replica databases (`DB_STICKY=true`).
  public static <T extends @Nullable Object> T withStickyScope(Callable<T> body) throws Exception {
    return ReadWriteSqlExecutor.callInStickyScope(body);
  }

  /// Runs `body` in a sticky read-after-write scope for read-replica databases (`DB_STICKY=true`).
  public static void withStickyScope(Runnable body) {
    ReadWriteSqlExecutor.runInStickyScope(body);
  }

  /// HTTP middleware binding a per-request sticky scope for read-replica databases.
  public static Middleware stickyMiddleware() {
    return ReadWriteSqlExecutor.stickyMiddleware();
  }

  /// Live snapshot of the active database's JDBC connection-pool metrics, or `null` when unavailable.
  public static @Nullable PoolStats poolStats() {
    return connection().poolStats();
  }

  /// Starts a query on a table, as `DB::table` does: `DB.table("posts").whereEq("id", 1)`.
  public static Query table(String table) {
    return Query.table(connection(), table);
  }

  /// Starts a query selecting from a derived table subquery (`from (<subquery>) as <alias>`).
  public static Query fromSub(Query subquery, String alias) {
    return Query.fromSub(connection(), subquery, alias);
  }

  public static <T> List<T> select(Class<T> type, String sql, @Nullable Object... args) {
    return connection().select(type, sql, args);
  }

  public static <T extends @Nullable Object> List<T> select(
      RowMapper<T> mapper, String sql, @Nullable Object... args) {
    return connection().select(mapper, sql, args);
  }

  public static <T> T selectOne(Class<T> type, String sql, @Nullable Object... args) {
    return connection().selectOne(type, sql, args);
  }

  public static <T extends @Nullable Object> T selectOne(
      RowMapper<T> mapper, String sql, @Nullable Object... args) {
    return connection().selectOne(mapper, sql, args);
  }

  public static void selectEach(Consumer<Row> action, String sql, @Nullable Object... args) {
    connection().selectEach(action, sql, args);
  }

  public static ExecResult exec(String sql, @Nullable Object... args) {
    return connection().exec(sql, args);
  }

  public static void unprepared(String sql) {
    connection().unprepared(sql);
  }

  /// See [Database#transaction(TransactionBody)]. Tasks started inside it with `Tasks.all` do
  /// not join it; they use their own connections.
  public static void transaction(TransactionBody body) throws Exception {
    connection().transaction(body);
  }

  public static <T extends @Nullable Object> T transactionValue(Callable<T> body)
      throws Exception {
    return connection().transactionValue(body);
  }

  public static void transactionWithAttempts(int attempts, TransactionBody body)
      throws Exception {
    connection().transactionWithAttempts(attempts, body);
  }

  public static void afterCommit(Runnable hook) {
    connection().afterCommit(hook);
  }

  public static boolean inTransaction() {
    return connection().inTransaction();
  }

  /// Runs `body` outside any enclosing ambient transaction.
  public static <T extends @Nullable Object> T outsideTransaction(Callable<T> body)
      throws Exception {
    return connection().outsideTransaction(body);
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
