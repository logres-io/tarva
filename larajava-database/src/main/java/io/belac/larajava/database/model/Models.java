package io.belac.larajava.database.model;

import io.belac.larajava.database.DB;
import io.belac.larajava.database.Database;
import io.belac.larajava.database.Identifiers;
import io.belac.larajava.database.In;
import io.belac.larajava.database.NotFoundException;
import io.belac.larajava.database.Raw;
import io.belac.larajava.database.Values;
import io.belac.larajava.database.query.Query;
import io.belac.larajava.foundation.Current;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Callable;
import org.jspecify.annotations.Nullable;

/// Reads and writes models on the bound database (`DB.connection()`), like Laravel Go's
/// `model` package. Models are immutable records: every write returns a new record.
///
/// ```java
/// Post post = Models.create(Post.class, Values.of(Post_.USER_ID, 7, Post_.TITLE, "Hi"));
/// post = Models.update(post, Values.of(Post_.TITLE, "Hello"));
/// List<Post> posts = Models.query(Post.class).latest().with("user").get();
/// Models.delete(post);
/// ```
///
/// (Named `Models` because `Model` is the annotation in this package.) Relationships are never
/// loaded lazily: an unloaded one is `null`; load it with `with(...)` or [#load].
public final class Models {

  private Models() {}

  // ---- Reading ---------------------------------------------------------------------------

  /// A query for `type`, with column checking and eager loading.
  public static <T> ModelQuery<T> query(Class<T> type) {
    return new ModelQuery<>(ModelMeta.of(type), DB.connection());
  }

  /// The model with this key; [NotFoundException] (a 404 in a handler) when there is none.
  public static <T> T find(Class<T> type, Object id) {
    ModelMeta<T> meta = ModelMeta.of(type);
    Database db = DB.connection();
    if (!isPlainValue(id)) {
      return new ModelQuery<>(meta, db).find(id);
    }
    // The statement `query(type).find(id)` builds, made once per model and dialect.
    String sql = ModelColumns.of(type).find(db.dialect());
    ModelQueryLog.record(sql);
    return db.selectOne(meta, sql, id, 1);
  }

  /// Whether `value` binds to one `?`; the builder writes null, raw SQL and `DB.in` otherwise.
  private static boolean isPlainValue(@Nullable Object value) {
    return value != null && !(value instanceof Raw) && !(value instanceof In);
  }

  /// The models with these keys, in no particular order; missing keys are skipped. Runs no
  /// query for no keys, and one per 1,000 keys.
  public static <T> List<T> findMany(Class<T> type, Collection<?> ids) {
    if (ids.isEmpty()) {
      return new ArrayList<>(0);
    }
    ModelMeta<T> meta = ModelMeta.of(type);
    List<T> models = new ArrayList<>(ids.size());
    for (List<?> chunk : Keys.chunks(ids)) {
      models.addAll(query(type).whereIn(meta.keyColumn(), chunk).get());
    }
    return models;
  }

  /// The model of the route parameter `param` (`/posts/{post}`), by key. A value that is not a
  /// key (not a number, or not a UUID) or names no row is a [NotFoundException], so the
  /// request answers 404.
  public static <T> T fromRoute(Class<T> type, String param) {
    ModelMeta<T> meta = ModelMeta.of(type);
    String value = Current.request().param(param);
    Object key;
    try {
      key = meta.keyType() == KeyType.UUID ? UUID.fromString(value) : Long.parseLong(value);
    } catch (IllegalArgumentException e) {
      throw new NotFoundException();
    }
    return find(type, key);
  }

  /// The model whose `column` equals the route parameter `param`, compared as a string
  /// (`/posts/{slug}`); [NotFoundException] when there is none.
  public static <T> T fromRouteBy(Class<T> type, String param, String column) {
    ModelQuery<T> query = query(type).whereEq(column, Current.request().param(param));
    return query.first();
  }

  /// Reads `model` again by key, as a new record with no relationships or counts loaded.
  /// [NotFoundException] when the row is gone.
  public static <T> T refresh(T model) {
    ModelMeta<T> meta = metaOf(model);
    return find(meta.type(), Keys.savedKey(meta, model, "refresh"));
  }

  /// Whether `a` and `b` are the same saved row: the same model class and the same key.
  public static boolean is(@Nullable Object a, @Nullable Object b) {
    if (a == null || b == null || a.getClass() != b.getClass()) {
      return false;
    }
    ModelMeta<Object> meta = metaOf(a);
    Object key = meta.key(a);
    return Keys.isSaved(key) && key.equals(meta.key(b));
  }

  /// The keys of `models`, in order.
  public static <T> List<Object> keys(List<T> models) {
    List<Object> keys = new ArrayList<>(models.size());
    for (T model : models) {
      keys.add(metaOf(model).key(model));
    }
    return keys;
  }

  // ---- Creating --------------------------------------------------------------------------

  /// Inserts a model and returns it. Every column must belong to the model; the key may be
  /// given only for a UUID key (one is generated otherwise, time-ordered v7). `created_at` and
  /// `updated_at` are set from the database clock unless given.
  ///
  /// Every column that is not nullable must be given, except the key, the timestamps and
  /// [DbDefault] columns: an [IllegalArgumentException] naming the missing columns is thrown
  /// before any SQL, as is one for a value of the wrong type.
  ///
  /// One statement runs, the insert, and the model is built from the values given, the key
  /// and the timestamps, as Laravel's `create` returns them. When a [DbDefault] column is left
  /// to the database, or a value is `DB.raw(...)`, the row is read back by key instead (a
  /// second statement).
  /// Inserts a model directly from a validated `@Input(fills = ...)` record.
  public static <T> T create(Class<T> type, Record form) {
    return create(type, Values.from(form));
  }

  /// Inserts a model from a validated `@Input(fills = ...)` record plus explicit column overrides
  /// (for example `Values.of(Post_.USER_ID, user.id())`), where overrides win over form fields.
  public static <T> T create(Class<T> type, Record form, Values overrides) {
    return create(type, Values.from(form).with(overrides));
  }

  public static <T> T create(Class<T> type, Values values) {
    ModelMeta<T> meta = ModelMeta.of(type);
    boolean uuid = meta.keyType() == KeyType.UUID;
    String key = meta.keyColumn();
    boolean raw = false;
    for (int i = 0; i < values.size(); i++) {
      String column = values.column(i);
      requireColumn(meta, column);
      if (!uuid && column.equals(key)) {
        throw new IllegalArgumentException(
            meta.type().getSimpleName() + ": the key '" + key + "' is assigned by the database");
      }
      raw |= values.value(i) instanceof Raw;
    }
    List<String> missing = missing(values, meta.requiredColumns());
    if (!missing.isEmpty()) {
      throw new IllegalArgumentException(
          meta.type().getSimpleName() + ": create needs a value for " + String.join(", ", missing));
    }
    Database db = DB.connection();
    Values row = withGenerated(db, meta, values);
    Query insert = ModelQueryLog.table(db, meta.table());
    boolean customWrite = meta.hasCustomWrite();
    if (raw || !missing(values, meta.dbDefaultColumns()).isEmpty()) {
      Values dbRow = customWrite ? encodeValues(meta, row) : row;
      Object id = uuid ? insertUuid(insert, dbRow, key) : insert.insertGetId(dbRow);
      return find(type, id);
    }
    // Built before the insert, so a value of the wrong type fails before any SQL.
    T model = meta.fromValues(row);
    Values dbRow = customWrite ? encodeModelValues(meta, row, model) : row;
    if (uuid) {
      insertUuid(insert, dbRow, key);
      return model;
    }
    return meta.with(model, key, insert.insertGetId(dbRow));
  }

  /// `values` with the timestamps not given and, for a UUID key, a new key.
  private static Values withGenerated(Database db, ModelMeta<?> meta, Values values) {
    String createdAt = meta.createdAtColumn();
    String updatedAt = meta.updatedAtColumn();
    String key = meta.keyColumn();
    Instant now = now(db);
    @Nullable Object[] added = new Object[6];
    int n = 0;
    if (createdAt != null && !values.has(createdAt)) {
      added[n++] = createdAt;
      added[n++] = now;
    }
    if (updatedAt != null && !values.has(updatedAt)) {
      added[n++] = updatedAt;
      added[n++] = now;
    }
    if (meta.keyType() == KeyType.UUID && values.get(key) == null) {
      added[n++] = key;
      added[n++] = UuidV7.next(db.clock());
    }
    return n == 0 ? values : values.with(Values.of(Arrays.copyOf(added, n)));
  }

  private static Object insertUuid(Query insert, Values row, String key) {
    insert.insert(row);
    return Objects.requireNonNull(row.get(key));
  }

  /// The columns of `columns` that `values` does not have, in order.
  private static List<String> missing(Values values, List<String> columns) {
    List<String> missing = List.of();
    for (String column : columns) {
      if (!values.has(column)) {
        if (missing.isEmpty()) {
          missing = new ArrayList<>(2);
        }
        missing.add(column);
      }
    }
    return missing;
  }

  /// The first model matching every column of `attributes`, or a new one created from
  /// `attributes` and `extra`.
  public static <T> T firstOrCreate(Class<T> type, Values attributes, Values extra) {
    List<T> found = matching(type, attributes).limit(1).get();
    return found.isEmpty() ? create(type, attributes.with(extra)) : found.getFirst();
  }

  /// [#firstOrCreate(Class, Values, Values)] with nothing extra.
  public static <T> T firstOrCreate(Class<T> type, Values attributes) {
    return firstOrCreate(type, attributes, Values.of());
  }

  /// The first model matching every column of `attributes` updated with `values`, or a new one
  /// created from both.
  public static <T> T updateOrCreate(Class<T> type, Values attributes, Values values) {
    List<T> found = matching(type, attributes).limit(1).get();
    return found.isEmpty()
        ? create(type, attributes.with(values))
        : update(found.getFirst(), values);
  }

  private static <T> ModelQuery<T> matching(Class<T> type, Values attributes) {
    ModelQuery<T> query = query(type);
    for (int i = 0; i < attributes.size(); i++) {
      query.whereEq(attributes.column(i), attributes.value(i));
    }
    return query;
  }

  // ---- Updating --------------------------------------------------------------------------

  /// Writes the columns of `values` that differ from `model` and returns the updated model,
  /// with `updated_at` refreshed. When nothing differs no statement runs and `model` itself is
  /// returned. The key and `created_at` cannot be changed. A `DB.raw(...)` value always
  /// counts as a change, and the row is then read back (its relationships are not kept).
  /// [NotFoundException] when the row is gone.
  /// Updates a model directly from a validated `@Input(fills = ...)` record.
  public static <T> T update(T model, Record form) {
    return update(model, Values.from(form));
  }

  /// Updates a model from a validated `@Input(fills = ...)` record plus explicit column overrides.
  public static <T> T update(T model, Record form, Values overrides) {
    return update(model, Values.from(form).with(overrides));
  }

  public static <T> T update(T model, Values values) {
    ModelMeta<T> meta = metaOf(model);
    for (int i = 0; i < values.size(); i++) {
      String column = values.column(i);
      requireColumn(meta, column);
      if (column.equals(meta.keyColumn()) || column.equals(meta.createdAtColumn())) {
        throw new IllegalArgumentException(
            meta.type().getSimpleName() + ": '" + column + "' cannot be updated");
      }
    }
    Object key = Keys.savedKey(meta, model, "update");
    T updated = model;
    @Nullable Object[] changes = new Object[values.size() * 2 + 2];
    int n = 0;
    boolean raw = false;
    boolean customWrite = meta.hasCustomWrite();
    for (int i = 0; i < values.size(); i++) {
      String column = values.column(i);
      Object value = values.value(i);
      Object sqlValue = value;
      if (value instanceof Raw) {
        raw = true;
      } else if (!meta.needsReencrypt(model, column) && Keys.same(meta.value(model, column), value)) {
        continue;
      } else {
        updated = meta.with(updated, column, value);
        if (customWrite) {
          sqlValue = meta.encodeColumn(column, meta.value(updated, column));
        }
      }
      changes[n++] = column;
      changes[n++] = sqlValue;
    }
    if (n == 0) {
      return model;
    }
    Database db = DB.connection();
    String updatedAt = meta.updatedAtColumn();
    if (updatedAt != null && !values.has(updatedAt)) {
      Instant now = now(db);
      updated = meta.with(updated, updatedAt, now);
      changes[n++] = updatedAt;
      changes[n++] = now;
    }
    writeRow(db, meta, key, Values.of(Arrays.copyOf(changes, n)));
    return raw ? find(meta.type(), key) : updated;
  }

  /// Writes every column of `model` except the key and `created_at`, refreshing `updated_at`,
  /// and returns the model with the new `updated_at`. [IllegalStateException] for a model
  /// that is not saved; [NotFoundException] when the row is gone.
  public static <T> T save(T model) {
    ModelMeta<T> meta = metaOf(model);
    Object key = Keys.savedKey(meta, model, "save");
    Database db = DB.connection();
    String updatedAt = meta.updatedAtColumn();
    T saved = updatedAt == null ? model : meta.with(model, updatedAt, now(db));
    boolean customWrite = meta.hasCustomWrite();
    ModelShape shape = ModelColumns.of(meta.type());
    String sql = shape.save(db.dialect());
    if (sql != null) {
      // The statement the builder would write below, made once per model and dialect.
      String[] columns = shape.saved();
      @Nullable Object[] args = new Object[columns.length + 1];
      for (int i = 0; i < columns.length; i++) {
        String col = columns[i];
        Object val = meta.value(saved, col);
        if (customWrite && meta.needsReencrypt(saved, col)) {
          saved = meta.with(saved, col, val);
          val = meta.value(saved, col);
        }
        args[i] = customWrite ? meta.encodeColumn(col, val) : val;
      }
      args[columns.length] = key;
      ModelQueryLog.record(sql);
      if (db.exec(sql, args).rowsAffected() == 0) {
        throw new NotFoundException();
      }
      return saved;
    }
    Values all = meta.values(saved);
    @Nullable Object[] pairs = new Object[all.size() * 2];
    int n = 0;
    for (int i = 0; i < all.size(); i++) {
      String column = all.column(i);
      if (!column.equals(meta.keyColumn()) && !column.equals(meta.createdAtColumn())) {
        Object val = all.value(i);
        if (customWrite && meta.needsReencrypt(saved, column)) {
          saved = meta.with(saved, column, val);
          val = meta.value(saved, column);
        }
        pairs[n++] = column;
        pairs[n++] = customWrite ? meta.encodeColumn(column, val) : val;
      }
    }
    writeRow(db, meta, key, Values.of(Arrays.copyOf(pairs, n)));
    return saved;
  }

  /// Adds `amount` to `column` in the database and returns the model with the new value
  /// (computed in memory) and `updated_at` refreshed. [NotFoundException] when the row is
  /// gone.
  public static <T> T increment(T model, String column, Number amount) {
    ModelMeta<T> meta = metaOf(model);
    requireColumn(meta, column);
    Object key = Keys.savedKey(meta, model, "increment");
    Object current = meta.value(model, column);
    if (!(current instanceof Number number)) {
      throw new IllegalArgumentException(
          meta.type().getSimpleName() + ": '" + column + "' is not a number");
    }
    Database db = DB.connection();
    T updated = meta.with(model, column, Keys.add(number, amount));
    String quoted = Identifiers.quote(db.dialect(), column);
    Values set = Values.of(column, DB.raw(quoted + " + ?", amount));
    String updatedAt = meta.updatedAtColumn();
    if (updatedAt != null) {
      Instant now = now(db);
      updated = meta.with(updated, updatedAt, now);
      set = set.with(updatedAt, now);
    }
    writeRow(db, meta, key, set);
    return updated;
  }

  /// [#increment(Object, String, Number)] by 1.
  public static <T> T increment(T model, String column) {
    return increment(model, column, 1L);
  }

  /// Subtracts `amount` from `column`; see [#increment(Object, String, Number)].
  public static <T> T decrement(T model, String column, Number amount) {
    return increment(model, column, Keys.negate(amount));
  }

  /// [#decrement(Object, String, Number)] by 1.
  public static <T> T decrement(T model, String column) {
    return increment(model, column, -1L);
  }

  /// `update table set … where key = ?`; [NotFoundException] when no row matched.
  private static <T> void writeRow(Database db, ModelMeta<T> meta, Object key, Values set) {
    Query query = ModelQueryLog.table(db, meta.table()).whereEq(meta.keyColumn(), key);
    if (query.update(set) == 0) {
      throw new NotFoundException();
    }
  }

  // ---- Deleting --------------------------------------------------------------------------

  /// Deletes the row of `model`; returns whether there was one.
  public static <T> boolean delete(T model) {
    ModelMeta<T> meta = metaOf(model);
    Object key = Keys.savedKey(meta, model, "delete");
    Database db = DB.connection();
    // `table(…).whereEq(key column, key).delete()`, written once per model and dialect.
    String sql = ModelColumns.of(meta.type()).delete(db.dialect());
    ModelQueryLog.record(sql);
    return db.exec(sql, key).rowsAffected() > 0;
  }

  /// Deletes the rows with these keys; returns how many were deleted.
  public static <T> long destroy(Class<T> type, Object... ids) {
    if (ids.length == 0) {
      return 0;
    }
    ModelMeta<T> meta = ModelMeta.of(type);
    Database db = DB.connection();
    long deleted = 0;
    for (List<Object> chunk : Keys.chunks(Arrays.asList(ids))) {
      deleted += ModelQueryLog.table(db, meta.table()).whereIn(meta.keyColumn(), chunk).delete();
    }
    return deleted;
  }

  // ---- Eager loading ---------------------------------------------------------------------

  /// `model` with the relationships of `paths` loaded (replacing any already loaded); see
  /// [ModelQuery#with(String...)].
  public static <T> T load(T model, String... paths) {
    return loadMany(List.of(model), paths).getFirst();
  }

  /// `models` with the relationships of `paths` loaded, one query per relationship level for
  /// the whole list, in a new list in the same order. No query for an empty list.
  public static <T> List<T> loadMany(List<T> models, String... paths) {
    return load(models, paths, false);
  }

  /// [#load] for the relationships that are `null` on `model` only.
  public static <T> T loadMissing(T model, String... paths) {
    return loadManyMissing(List.of(model), paths).getFirst();
  }

  /// [#loadMany] for each model whose relationship is `null`. A relationship already loaded
  /// is kept, and the rest of a path is loaded onto the models it holds: on posts whose
  /// comments are loaded, `"comments.writer"` loads each comment's missing writer (in one
  /// query for all of them) and returns the posts rebuilt with those comments.
  public static <T> List<T> loadManyMissing(List<T> models, String... paths) {
    return load(models, paths, true);
  }

  private static <T> List<T> load(List<T> models, String[] paths, boolean missingOnly) {
    if (models.isEmpty()) {
      return new ArrayList<>(0);
    }
    ModelMeta<T> meta = metaOf(models.getFirst());
    List<EagerPath> roots = new ArrayList<>(paths.length);
    for (String path : paths) {
      EagerPath.add(roots, meta, path);
    }
    return EagerLoader.load(DB.connection(), meta, models, roots, missingOnly);
  }

  // ---- Many-to-many ----------------------------------------------------------------------

  /// Adds pivot rows linking `parent` to `ids` (keys or models of the related type) of the
  /// belongs-to-many `relation`, in one insert.
  public static <T> void attach(T parent, String relation, Object... ids) {
    if (ids.length > 0) {
      Pivots.attach(DB.connection(), parent, relation, Arrays.asList(ids));
    }
  }

  /// Removes the pivot rows linking `parent` to `ids`, or every pivot row of `parent` when no
  /// ids are given; returns how many were removed.
  public static <T> long detach(T parent, String relation, Object... ids) {
    return Pivots.detach(DB.connection(), parent, relation, Arrays.asList(ids));
  }

  /// Makes the pivot rows of `parent` link exactly `ids` (keys or models), in one
  /// transaction: removes the others and adds the missing ones.
  public static <T> Changes sync(T parent, String relation, Collection<?> ids) {
    return Pivots.sync(DB.connection(), parent, relation, ids);
  }

  // ---- Helpers ---------------------------------------------------------------------------

  /// The metadata of a model's class. Model records are final, so the class is exact.
  @SuppressWarnings("unchecked")
  static <T> ModelMeta<T> metaOf(T model) {
    return (ModelMeta<T>) ModelMeta.of(model.getClass());
  }

  /// Runs `body` in a transaction, rethrowing unchecked exceptions as they are.
  static <R> R inTransaction(Database db, Callable<R> body) {
    try {
      return db.transactionValue(body);
    } catch (RuntimeException e) {
      throw e;
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  private static void requireColumn(ModelMeta<?> meta, String column) {
    if (!meta.hasColumn(column)) {
      throw new IllegalArgumentException(
          meta.type().getSimpleName() + " has no column '" + column + "'");
    }
  }

  static <T> Values encodeValues(ModelMeta<T> meta, Values values) {
    @Nullable Object[] pairs = new Object[values.size() * 2];
    for (int i = 0; i < values.size(); i++) {
      String col = values.column(i);
      Object val = values.value(i);
      pairs[2 * i] = col;
      pairs[2 * i + 1] = val instanceof Raw ? val : meta.encodeColumn(col, val);
    }
    return Values.of(pairs);
  }

  private static <T> Values encodeModelValues(ModelMeta<T> meta, Values row, T model) {
    @Nullable Object[] pairs = new Object[row.size() * 2];
    for (int i = 0; i < row.size(); i++) {
      String col = row.column(i);
      Object val = row.value(i);
      pairs[2 * i] = col;
      pairs[2 * i + 1] = val instanceof Raw ? val : meta.encodeColumn(col, meta.value(model, col));
    }
    return Values.of(pairs);
  }

  /// The database clock, to the microsecond, so a value read back equals the value written.
  private static Instant now(Database db) {
    return db.clock().instant().truncatedTo(ChronoUnit.MICROS);
  }
}
