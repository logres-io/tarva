package dev.seroni.database.model;

import dev.seroni.database.Database;
import dev.seroni.database.query.Query;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import org.jspecify.annotations.Nullable;

/// A debugging aid: records the statements the model layer runs, to check that eager loading
/// stays at one query per relationship level.
///
/// ```java
/// Captured<List<Post>> run = ModelQueryLog.capture(() ->
///     Models.query(Post.class).with("user", "comments").get());
/// assert run.statements().size() == 3;
/// ```
///
/// Each entry is the exact SQL of one statement, as sent to the database: selects, counts and
/// other aggregates, each page of `chunkById` and `lazyById`, inserts, updates, deletes and
/// pivot writes. Bound values are never recorded. Only statements run by [Models] and
/// [ModelQuery] on the current thread inside the body are recorded; raw `DB.*` calls are not.
/// Outside [#capture] recording costs one check per statement.
public final class ModelQueryLog {

  private static final ScopedValue<List<String>> STATEMENTS = ScopedValue.newInstance();

  private ModelQueryLog() {}

  /// Runs `body` and returns its result with the statements the model layer ran meanwhile.
  public static <T extends @Nullable Object> Captured<T> capture(Callable<T> body)
      throws Exception {
    List<String> statements = new ArrayList<>();
    T result = ScopedValue.where(STATEMENTS, statements).call(body::call);
    return new Captured<>(result, statements);
  }

  /// A query on `table` whose statements are recorded while a [#capture] runs. Every query
  /// of the model layer starts here.
  static Query table(Database db, String table) {
    return db.table(table).onStatement(ModelQueryLog::record);
  }

  /// Records a statement the model layer runs without a [Query], while a [#capture] runs.
  static void record(String sql) {
    recordStatement(sql);
  }

  /// Records a SQL statement executed by typed SQL or model internals while a [#capture] runs.
  public static void recordStatement(String sql) {
    if (STATEMENTS.isBound()) {
      STATEMENTS.get().add(sql);
    }
  }
}
