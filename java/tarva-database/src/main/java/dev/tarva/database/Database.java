package dev.tarva.database;

import dev.tarva.concurrent.Threads;
import dev.tarva.database.model.GlobalScopes;
import dev.tarva.database.model.ModelHooks;
import dev.tarva.database.model.ModelJsonModule;
import dev.tarva.database.query.Query;
import dev.tarva.foundation.BootContext;
import dev.tarva.foundation.ServiceKey;
import dev.tarva.json.Json;
import java.time.InstantSource;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/// A connection pool and everything that runs on it: raw queries, row mapping, transactions.
///
/// Register it once and use it through [DB]:
///
/// ```java
/// Application.configure().withServices(Database.KEY, Database::boot)
/// ```
///
/// Statements use `?` placeholders on every database and bind their arguments; see
/// [#select(Class, String, Object...)] for the types that can be bound.
///
/// Inside [#transaction(TransactionBody)], every statement on the same thread joins the
/// transaction. Work started on other threads, such as `Tasks.all(...)`, does **not** join it:
/// a connection is not safe to share between threads, so those tasks use their own connections
/// and do not see uncommitted changes.
public final class Database implements AutoCloseable {

  /// The service key `DB` reads.
  public static final ServiceKey<Database> KEY = ServiceKey.create("database");

  private static final Pattern SINGLE_CHANGE =
      Pattern.compile("\\s*(insert|update|delete|replace)\\b", Pattern.CASE_INSENSITIVE);

  private static final Logger LOG = LoggerFactory.getLogger(Database.class);

  private final SqlExecutor executor;
  private final Dialect dialect;
  private final InstantSource clock;
  private final TimePrecision timePrecision;
  private final ModelHooks hooks = new ModelHooks();
  private final GlobalScopes globalScopes = new GlobalScopes();
  private final ScopedValue<Transaction> transaction = ScopedValue.newInstance();

  Database(SqlExecutor executor, Dialect dialect, InstantSource clock) {
    this(executor, dialect, clock, TimePrecision.MICROS);
  }

  Database(SqlExecutor executor, Dialect dialect, InstantSource clock, TimePrecision timePrecision) {
    this.executor = executor;
    this.dialect = dialect;
    this.clock = clock;
    this.timePrecision = timePrecision;
  }

  /// The service factory: reads [DatabaseConfig] from the app's config and closes the pool
  /// when the app closes.
  public static Database boot(BootContext ctx) {
    Database db = open(DatabaseConfig.from(ctx.config()), ctx.threads(), ctx.clock());
    ctx.onClose(db::close);
    return db;
  }

  /// Opens a pool. Connections open when first needed; the pool's helper threads are virtual
  /// and its housekeeping runs on `threads.scheduler()`. Installs [ModelJsonModule] in the
  /// application's [Json] mapper, so models are written as Laravel writes them.
  public static Database open(DatabaseConfig config, Threads threads, InstantSource clock) {
    return openPool(config, threads, clock, null);
  }

  /// Opens a pool that shares `limit` with other pools, such as one pool per tenant.
  public static Database open(
      DatabaseConfig config, Threads threads, InstantSource clock, SharedConnectionLimit limit) {
    return openPool(config, threads, clock, limit);
  }

  private static Database openPool(
      DatabaseConfig config,
      Threads threads,
      InstantSource clock,
      @Nullable SharedConnectionLimit limit) {
    SqlExecutor primary = JdbcExecutor.open(config, threads, limit);
    SqlExecutor executor = primary;
    if (config.readUrl() != null) {
      SqlExecutor replica = JdbcExecutor.open(config.forReadReplica(), threads);
      executor = new ReadWriteSqlExecutor(primary, replica, config.sticky());
    }
    return open(executor, config.url().dialect(), clock, config.timePrecision());
  }

  /// Opens a [Database] backed by a custom [SqlExecutor] (such as `tarva-database-vertx`).
  public static Database open(SqlExecutor executor, Dialect dialect, InstantSource clock) {
    return open(executor, dialect, clock, TimePrecision.MICROS);
  }

  /// Opens a [Database] backed by a custom [SqlExecutor] with an explicit timestamp precision.
  public static Database open(
      SqlExecutor executor, Dialect dialect, InstantSource clock, TimePrecision timePrecision) {
    Json.install(ModelJsonModule.INSTANCE);
    return new Database(executor, dialect, clock, timePrecision);
  }

  public Dialect dialect() {
    return dialect;
  }

  /// The application's clock, for timestamps written by the query builder.
  public InstantSource clock() {
    return clock;
  }

  /// Configured timestamp precision for model writes (`DB_TIME_PRECISION`).
  public TimePrecision timePrecision() {
    return timePrecision;
  }

  /// Current instant from [#clock()], truncated to [#timePrecision()].
  public java.time.Instant now() {
    return timePrecision.truncate(clock.instant());
  }

  /// Model lifecycle observer registry scoped to this database.
  public ModelHooks hooks() {
    return hooks;
  }

  /// Named global model query scope registry scoped to this database.
  public GlobalScopes globalScopes() {
    return globalScopes;
  }

  /// Live snapshot of JDBC connection-pool occupancy and counters, or `null` on backends without
  /// a [ConnectionPool].
  public @Nullable PoolStats poolStats() {
    return executor.poolStats();
  }

  // ---- Raw queries -----------------------------------------------------------------------

  /// Runs a query and maps every row to `type`: a record (by snake_case column), [Row], or a
  /// scalar type read from the first column. Returns a new list, empty when there are no rows.
  ///
  /// Arguments may be `String`, any `Number`, `Boolean`, `Instant` (stored in UTC), `LocalDate`,
  /// `LocalDateTime`, `LocalTime`, `UUID`, `byte[]`, an enum (its name), `null`, or
  /// `DB.in(collection)`, which stands for a whole list.
  public <T> List<T> select(Class<T> type, String sql, @Nullable Object... args) {
    return select(RowMapper.of(type), sql, args);
  }

  /// Runs a query and maps every row with `mapper`.
  public <T extends @Nullable Object> List<T> select(
      RowMapper<T> mapper, String sql, @Nullable Object... args) {
    MappingSink<T> sink = new MappingSink<>(mapper, false);
    query(sql, args, sink);
    return sink.rows();
  }

  /// The first row as `type`; [NotFoundException] (a 404 in a handler) when there is none.
  public <T> T selectOne(Class<T> type, String sql, @Nullable Object... args) {
    return selectOne(RowMapper.of(type), sql, args);
  }

  /// The first row mapped by `mapper`; [NotFoundException] when there is none.
  public <T extends @Nullable Object> T selectOne(
      RowMapper<T> mapper, String sql, @Nullable Object... args) {
    MappingSink<T> sink = new MappingSink<>(mapper, true);
    query(sql, args, sink);
    if (!sink.found()) {
      throw new NotFoundException();
    }
    return sink.first();
  }

  /// Hands each row to `action` as it is read, without collecting them. The [Row] is only valid
  /// during the call.
  public void selectEach(Consumer<Row> action, String sql, @Nullable Object... args) {
    query(sql, args, row -> {
      action.accept(row);
      return true;
    });
  }

  /// Runs an insert, update, delete or DDL statement. An insert, update or delete outside a
  /// transaction that the database undoes to end a deadlock runs again, up to 5 times.
  public ExecResult exec(String sql, @Nullable Object... args) {
    String expanded = Placeholders.hasIn(args) ? Placeholders.expand(sql, args) : sql;
    @Nullable Object[] values = Placeholders.hasIn(args) ? Placeholders.flatten(args) : args;
    for (int attempt = 1; ; attempt++) {
      try {
        return runner().update(expanded, values);
      } catch (QueryException e) {
        if (e.failure() != DatabaseFailure.DEADLOCK
            || attempt == 5
            || current() != null
            || !SINGLE_CHANGE.matcher(sql).lookingAt()) {
          throw e;
        }
        pauseBeforeRetry(attempt);
      }
    }
  }

  /// Waits for a random moment, so that callers that got in each other's way do not meet again.
  private static void pauseBeforeRetry(int attempt) {
    long most = 5L << Math.min(attempt, 6);
    LockSupport.parkNanos(ThreadLocalRandom.current().nextLong(1, most + 1) * 1_000_000);
  }

  /// Runs SQL as written, with nothing bound; on SQLite and PostgreSQL it may hold several
  /// statements (MySQL needs `allowMultiQueries=true` in the URL for that). Never build it
  /// from user input.
  public void unprepared(String sql) {
    runner().script(sql);
  }

  private void query(String sql, @Nullable Object[] args, RowSink sink) {
    if (Placeholders.hasIn(args)) {
      runner().query(Placeholders.expand(sql, args), Placeholders.flatten(args), sink);
    } else {
      runner().query(sql, args, sink);
    }
  }

  private SqlRunner runner() {
    Transaction tx = current();
    return tx != null ? tx.session() : executor;
  }

  // ---- Transactions ----------------------------------------------------------------------

  /// Starts a query on a table of this database.
  public Query table(String table) {
    return Query.table(this, table);
  }

  /// Starts a query selecting from a derived table subquery (`from (<subquery>) as <alias>`).
  public Query fromSub(Query subquery, String alias) {
    return Query.fromSub(this, subquery, alias);
  }

  /// Whether this thread is inside a transaction of this database.
  public boolean inTransaction() {
    return current() != null;
  }

  /// Executes `body` directly against the base connection pool, bypassing any ambient transaction
  /// (for example to write an audit log even if the enclosing transaction later rolls back).
  public <T extends @Nullable Object> T outsideTransaction(Callable<T> body) throws Exception {
    if (!transaction.isBound()) {
      return body.call();
    }
    return ScopedValue.where(transaction, null).call(body::call);
  }

  /// Runs a query and streams mapped rows lazily (collecting via the runner sink into a stream).
  public <T extends @Nullable Object> java.util.stream.Stream<T> cursor(
      RowMapper<T> mapper, String sql, @Nullable Object... args) {
    return select(mapper, sql, args).stream();
  }

  private @Nullable Transaction current() {
    if (!transaction.isBound()) {
      return null;
    }
    Transaction tx = transaction.get();
    return tx != null && tx.owner() == Thread.currentThread() ? tx : null;
  }

  /// Runs `body` in a transaction: commits when it returns, rolls back and rethrows when it
  /// throws. Inside another transaction it runs in a savepoint, and a failure rolls back only
  /// the savepoint's work (then rethrows).
  public void transaction(TransactionBody body) throws Exception {
    transactionValue(() -> {
      body.run();
      return null;
    });
  }

  /// [#transaction(TransactionBody)] for a body with a result.
  public <T extends @Nullable Object> T transactionValue(Callable<T> body) throws Exception {
    Transaction outer = current();
    return outer != null ? nested(outer, body) : outermost(body);
  }

  /// [#transaction(TransactionBody)], retried up to `attempts` times in all when the database
  /// reports a deadlock or lock timeout. Inside another transaction it runs once, since only
  /// the outermost transaction can be retried.
  public void transactionWithAttempts(int attempts, TransactionBody body) throws Exception {
    transactionValueWithAttempts(attempts, () -> {
      body.run();
      return null;
    });
  }

  /// [#transactionWithAttempts(int, TransactionBody)] for a body with a result.
  public <T extends @Nullable Object> T transactionValueWithAttempts(int attempts, Callable<T> body)
      throws Exception {
    if (attempts < 1) {
      throw new IllegalArgumentException("attempts must be at least 1, not " + attempts);
    }
    if (current() != null) {
      return transactionValue(body);
    }
    for (int attempt = 1; ; attempt++) {
      try {
        return transactionValue(body);
      } catch (QueryException e) {
        if (!e.failure().isRetryable() || attempt >= attempts) {
          throw e;
        }
        LOG.atDebug()
            .setMessage("transaction retried")
            .addKeyValue("failure", e.failure())
            .addKeyValue("attempt", attempt + 1)
            .log();
        pauseBeforeRetry(attempt);
      }
    }
  }

  /// Runs `hook` after the outermost transaction commits, in the order added; right away when
  /// no transaction is open. Dropped if the transaction (or the savepoint it was added in)
  /// rolls back. A failing hook is logged and does not undo the commit.
  public void afterCommit(Runnable hook) {
    Transaction tx = current();
    if (tx == null) {
      hook.run();
    } else {
      tx.addHook(hook);
    }
  }

  private <T extends @Nullable Object> T outermost(Callable<T> body) throws Exception {
    SqlSession session = executor.begin();
    Transaction tx = new Transaction(session, Thread.currentThread());
    T result;
    try {
      result = ScopedValue.where(transaction, tx)
          .where(dev.tarva.foundation.AfterCommit.HOOK, this::afterCommit)
          .call(body::call);
      session.commit();
    } catch (Throwable e) {
      try {
        session.rollback();
      } catch (RuntimeException rollbackFailure) {
        e.addSuppressed(rollbackFailure);
      }
      throw e;
    } finally {
      session.close();
    }
    tx.runAfterCommit();
    return result;
  }

  private <T extends @Nullable Object> T nested(Transaction tx, Callable<T> body)
      throws Exception {
    int hooks = tx.hookCount();
    String savepoint = tx.pushSavepoint();
    try {
      T result;
      try {
        result = body.call();
      } catch (Throwable e) {
        try {
          tx.session().rollbackToSavepoint(savepoint);
          tx.session().releaseSavepoint(savepoint);
        } catch (RuntimeException rollbackFailure) {
          e.addSuppressed(rollbackFailure);
        }
        tx.dropHooksFrom(hooks);
        throw e;
      }
      tx.session().releaseSavepoint(savepoint);
      return result;
    } finally {
      tx.popSavepoint();
    }
  }

  // ---- Lifecycle -------------------------------------------------------------------------

  public boolean isClosed() {
    return executor.isClosed();
  }

  @Nullable StatementCache statementCache() {
    return executor instanceof JdbcExecutor jdbcExecutor ? jdbcExecutor.statementCache() : null;
  }

  /// Closes every connection. Statements after this fail with [QueryException].
  @Override
  public void close() {
    executor.close();
  }
}
