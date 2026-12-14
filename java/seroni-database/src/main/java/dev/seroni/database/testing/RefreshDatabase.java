package dev.seroni.database.testing;

import dev.seroni.database.DB;
import dev.seroni.database.Database;
import dev.seroni.database.TransactionBody;
import dev.seroni.database.migrations.Migration;
import dev.seroni.database.migrations.Migrator;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;

/// Test database lifecycle helper matching Laravel's `RefreshDatabase` trait: drops and migrates
/// the schema once per [Database] instance, then isolates each test body inside a rolling-back
/// transaction via [DatabaseTransactions].
///
/// ```java
/// private static final RefreshDatabase REFRESH = RefreshDatabase.of(AppMigrations.all());
///
/// @Test
/// void creates_post() throws Exception {
///   REFRESH.run(db, () -> {
///     // schema is fresh; any writes are rolled back automatically when the lambda returns
///   });
/// }
/// ```
public final class RefreshDatabase {

  private final List<Migration> migrations;
  private final Set<Database> migrated =
      Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

  private RefreshDatabase(List<Migration> migrations) {
    this.migrations = List.copyOf(migrations);
  }

  /// Creates a [RefreshDatabase] helper for the given list of migrations.
  public static RefreshDatabase of(List<Migration> migrations) {
    return new RefreshDatabase(migrations);
  }

  /// Drops all tables and runs all `migrations` on `db`.
  public static List<String> migrateFresh(Database db, List<Migration> migrations)
      throws Exception {
    return new Migrator(db, migrations).fresh();
  }

  /// Drops all tables and runs all `migrations` on the bound [DB#connection()].
  public static List<String> migrateFresh(List<Migration> migrations) throws Exception {
    return migrateFresh(DB.connection(), migrations);
  }

  /// Ensures `db` has been freshly migrated once by this [RefreshDatabase] instance. Subsequent
  /// calls with the same `db` are a no-op until [#reset()] or [#fresh(Database)] is called.
  public void ensureMigrated(Database db) throws Exception {
    synchronized (migrated) {
      if (migrated.contains(db)) {
        return;
      }
      new Migrator(db, migrations).fresh();
      migrated.add(db);
    }
  }

  /// Ensures the bound [DB#connection()] has been freshly migrated once.
  public void ensureMigrated() throws Exception {
    ensureMigrated(DB.connection());
  }

  /// Unconditionally drops all tables and re-runs every migration on `db`.
  public List<String> fresh(Database db) throws Exception {
    synchronized (migrated) {
      List<String> ran = new Migrator(db, migrations).fresh();
      migrated.add(db);
      return ran;
    }
  }

  /// Ensures `db` is migrated once, then runs `body` inside a transaction that always rolls back.
  public void run(Database db, TransactionBody body) throws Exception {
    ensureMigrated(db);
    DatabaseTransactions.run(db, body);
  }

  /// Ensures the bound [DB#connection()] is migrated once, then runs `body` inside a transaction
  /// that always rolls back.
  public void run(TransactionBody body) throws Exception {
    run(DB.connection(), body);
  }

  /// Clears the remembered migration state so the next [#ensureMigrated] or [#run] migrates fresh.
  public void reset() {
    migrated.clear();
  }
}
