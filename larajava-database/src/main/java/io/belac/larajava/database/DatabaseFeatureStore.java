package io.belac.larajava.database;

import io.belac.larajava.feature.FeatureStore;
import io.belac.larajava.json.Json;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// Database-backed [FeatureStore] persisting resolved feature values in a `features` table across
/// SQLite, PostgreSQL, and MySQL.
public final class DatabaseFeatureStore implements FeatureStore {

  private final Database db;
  private final String table;

  public DatabaseFeatureStore(Database db) {
    this(db, "features");
  }

  public DatabaseFeatureStore(Database db, String table) {
    this.db = db;
    this.table = table;
  }

  /// Creates the backing `features` table if it does not yet exist.
  public DatabaseFeatureStore ensureTable() {
    char q = db.dialect().identifierQuote();
    db.unprepared(
        "CREATE TABLE IF NOT EXISTS "
            + q
            + table
            + q
            + " ("
            + "name VARCHAR(255) NOT NULL, "
            + "scope VARCHAR(255) NOT NULL, "
            + "value TEXT NOT NULL, "
            + "updated_at VARCHAR(64) NOT NULL, "
            + "PRIMARY KEY (name, scope)"
            + ")");
    return this;
  }

  @Override
  public boolean has(String feature, String scopeKey) {
    return db.table(table).where("name", "=", feature).where("scope", "=", scopeKey).exists();
  }

  @Override
  public @Nullable Object get(String feature, String scopeKey) {
    List<String> rows =
        db.table(table)
            .where("name", "=", feature)
            .where("scope", "=", scopeKey)
            .pluck(String.class, "value");
    return rows.isEmpty() ? null : decodeValue(rows.getFirst());
  }

  @Override
  public void set(String feature, String scopeKey, @Nullable Object value) {
    String encoded = Json.string(value);
    String now = db.now().toString();
    long updated =
        db.table(table)
            .where("name", "=", feature)
            .where("scope", "=", scopeKey)
            .update(Values.of("value", encoded, "updated_at", now));
    if (updated == 0) {
      db.table(table)
          .insert(
              Values.of("name", feature, "scope", scopeKey, "value", encoded, "updated_at", now));
    }
  }

  @Override
  public void delete(String feature, String scopeKey) {
    db.table(table).where("name", "=", feature).where("scope", "=", scopeKey).delete();
  }

  @Override
  public void purge(String feature) {
    db.table(table).where("name", "=", feature).delete();
  }

  @Override
  public void purgeAll() {
    db.table(table).delete();
  }

  @Override
  public Map<String, @Nullable Object> allForScope(String scopeKey) {
    Map<String, @Nullable Object> out = new LinkedHashMap<>();
    List<Row> rows =
        db.table(table)
            .select("name", "value")
            .where("scope", "=", scopeKey)
            .orderBy("name")
            .get(Row.class);
    for (Row row : rows) {
      String name = row.get(0, String.class);
      String raw = row.get(1, String.class);
      if (name != null) {
        out.put(name, raw == null ? null : decodeValue(raw));
      }
    }
    return Collections.unmodifiableMap(out);
  }

  private static @Nullable Object decodeValue(String json) {
    if ("null".equals(json)) {
      return null;
    }
    return Json.read(json.getBytes(StandardCharsets.UTF_8), Object.class);
  }
}
