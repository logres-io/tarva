package dev.tarva.database.model;

import dev.tarva.database.DB;
import dev.tarva.database.Database;
import dev.tarva.database.Identifiers;
import dev.tarva.database.In;
import dev.tarva.database.NotFoundException;
import dev.tarva.database.OptimisticLockException;
import dev.tarva.database.Raw;
import dev.tarva.database.Row;
import dev.tarva.database.Values;
import dev.tarva.database.query.Query;
import dev.tarva.foundation.Current;
import dev.tarva.http.Request;
import dev.tarva.http.Response;
import dev.tarva.support.Str;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.function.Function;
import java.util.function.UnaryOperator;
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

  private static final ScopedValue<Boolean> SUPPRESS_EVENTS = ScopedValue.newInstance();

  private Models() {}

  // ---- Hooks & events --------------------------------------------------------------------

  /// The lifecycle hook registry on the bound database.
  public static ModelHooks hooks() {
    return DB.connection().hooks();
  }

  /// Registers a lifecycle [ModelObserver] for `type` on the bound database.
  public static <T> void observe(Class<T> type, ModelObserver<T> observer) {
    DB.connection().hooks().observe(type, observer);
  }

  /// Registers or replaces a named global query scope for `modelClass` on the bound database.
  public static <T> void addGlobalScope(
      Class<T> modelClass, String name, UnaryOperator<ModelQuery<T>> scope) {
    DB.connection().globalScopes().add(modelClass, name, scope);
  }

  /// Removes a named global query scope from `modelClass` on the bound database.
  public static boolean removeGlobalScope(Class<?> modelClass, String name) {
    return DB.connection().globalScopes().remove(modelClass, name);
  }

  /// Removes all registered global query scopes for `modelClass` on the bound database.
  public static void clearGlobalScopes(Class<?> modelClass) {
    DB.connection().globalScopes().clear(modelClass);
  }

  /// Runs `body` without invoking model observers or dispatching [ModelEvent]s.
  public static <R extends @Nullable Object> R withoutEvents(Callable<R> body) throws Exception {
    return ScopedValue.where(SUPPRESS_EVENTS, Boolean.TRUE).call(body::call);
  }

  /// Runs `body` without invoking model observers or dispatching [ModelEvent]s.
  public static void withoutEvents(Runnable body) {
    ScopedValue.where(SUPPRESS_EVENTS, Boolean.TRUE).run(body);
  }

  private static boolean eventsSuppressed() {
    return SUPPRESS_EVENTS.isBound() && SUPPRESS_EVENTS.get();
  }

  // ---- Reading ---------------------------------------------------------------------------

  /// A query for `type`, with column checking and eager loading.
  public static <T> ModelQuery<T> query(Class<T> type) {
    return new ModelQuery<>(ModelMeta.of(type), DB.connection());
  }

  /// The model with this key; [NotFoundException] (a 404 in a handler) when there is none.
  public static <T> T find(Class<T> type, Object id) {
    ModelMeta<T> meta = ModelMeta.of(type);
    Database db = DB.connection();
    if (!isPlainValue(id) || db.globalScopes().hasScopes(type)) {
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
  /// key (not a number, not a UUID, or not a ULID) or names no row is a [NotFoundException], so
  /// the request answers 404.
  public static <T> T fromRoute(Class<T> type, String param) {
    ModelMeta<T> meta = ModelMeta.of(type);
    String value = Current.request().param(param);
    Object key;
    try {
      key = switch (meta.keyType()) {
        case UUID -> UUID.fromString(value);
        case ULID -> {
          if (!Str.isUlid(value)) {
            throw new NotFoundException();
          }
          yield value;
        }
        case LONG -> Long.parseLong(value);
      };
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
    Database db = DB.connection();
    boolean suppress = eventsSuppressed();
    boolean hasHooks = !suppress && db.hooks().hasObservers(type);
    Values effective = hasHooks ? db.hooks().beforeCreate(type, values) : values;
    boolean clientKey = meta.keyType().isClientAssigned();
    String key = meta.keyColumn();
    boolean raw = false;
    for (int i = 0; i < effective.size(); i++) {
      String column = effective.column(i);
      requireColumn(meta, column);
      if (!clientKey && column.equals(key)) {
        throw new IllegalArgumentException(
            meta.type().getSimpleName() + ": the key '" + key + "' is assigned by the database");
      }
      raw |= effective.value(i) instanceof Raw;
    }
    List<String> missing = missing(effective, meta.requiredColumns());
    if (!missing.isEmpty()) {
      throw new IllegalArgumentException(
          meta.type().getSimpleName() + ": create needs a value for " + String.join(", ", missing));
    }
    Values row = withGenerated(db, meta, effective);
    Query insert = ModelQueryLog.table(db, meta.table());
    boolean customWrite = meta.hasCustomWrite();
    T created;
    if (raw || !missing(effective, meta.dbDefaultColumns()).isEmpty()) {
      Values dbRow = customWrite ? encodeValues(meta, row) : row;
      Object id = clientKey ? insertUuid(insert, dbRow, key) : insert.insertGetId(dbRow);
      created = find(type, id);
    } else {
      // Built before the insert, so a value of the wrong type fails before any SQL.
      T model = meta.fromValues(row);
      Values dbRow = customWrite ? encodeModelValues(meta, row, model) : row;
      if (clientKey) {
        insertUuid(insert, dbRow, key);
        created = model;
      } else {
        created = meta.with(model, key, insert.insertGetId(dbRow));
      }
    }
    if (hasHooks) {
      db.hooks().afterCreate(type, created);
    }
    if (!suppress && ModelEvents.isDispatcherBound()) {
      ModelEvents.dispatch(new ModelCreated<>(created));
    }
    return created;
  }

  /// `values` with the timestamps not given, initial `@Version` (`1`), and a client-assigned key.
  private static Values withGenerated(Database db, ModelMeta<?> meta, Values values) {
    String createdAt = meta.createdAtColumn();
    String updatedAt = meta.updatedAtColumn();
    String versionCol = meta.versionColumn();
    String key = meta.keyColumn();
    Instant now = now(db);
    @Nullable Object[] added = new Object[8];
    int n = 0;
    if (createdAt != null && !values.has(createdAt)) {
      added[n++] = createdAt;
      added[n++] = now;
    }
    if (updatedAt != null && !values.has(updatedAt)) {
      added[n++] = updatedAt;
      added[n++] = now;
    }
    if (versionCol != null && !values.has(versionCol)) {
      added[n++] = versionCol;
      added[n++] = 1L;
    }
    if (meta.keyType() == KeyType.UUID && values.get(key) == null) {
      added[n++] = key;
      added[n++] = UuidV7.next(db.clock());
    } else if (meta.keyType() == KeyType.ULID && !Keys.isSaved(values.get(key))) {
      added[n++] = key;
      added[n++] = Str.ulid(db.clock());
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

  /// Bulk-inserts `rows` for `type` in chunks (500 per statement), validating columns and
  /// required fields, populating timestamps and UUID v7 keys, and encoding custom columns.
  /// Does not fire per-model observers/events. Returns the number of rows inserted.
  public static <T> int insertMany(Class<T> type, List<Values> rows) {
    if (rows.isEmpty()) {
      return 0;
    }
    ModelMeta<T> meta = ModelMeta.of(type);
    Database db = DB.connection();
    List<Values> prepared = prepareBulkRows(db, meta, rows);
    int chunkSize = 500;
    for (int i = 0; i < prepared.size(); i += chunkSize) {
      List<Values> slice = prepared.subList(i, Math.min(i + chunkSize, prepared.size()));
      ModelQueryLog.table(db, meta.table()).insert(slice.toArray(new Values[0]));
    }
    return prepared.size();
  }

  /// Creates and returns every row in `rows` through [#create(Class, Values)] (running observers
  /// and dispatching events for each).
  public static <T> List<T> createMany(Class<T> type, List<Values> rows) {
    if (rows.isEmpty()) {
      return List.of();
    }
    List<T> created = new ArrayList<>(rows.size());
    for (Values row : rows) {
      created.add(create(type, row));
    }
    return created;
  }

  /// Bulk-upserts `rows` for `type`, validating columns, populating timestamps and UUID v7 keys,
  /// and encoding custom columns. When `updateColumns` is non-null and the model has `updated_at`,
  /// `updated_at` is included in the update list automatically.
  public static <T> long upsert(
      Class<T> type,
      List<Values> rows,
      List<String> uniqueBy,
      @Nullable List<String> updateColumns) {
    if (rows.isEmpty()) {
      return 0;
    }
    ModelMeta<T> meta = ModelMeta.of(type);
    for (String col : uniqueBy) {
      requireColumn(meta, col);
    }
    List<String> effectiveUpdate = updateColumns;
    if (updateColumns != null) {
      for (String col : updateColumns) {
        requireColumn(meta, col);
      }
      String updatedAt = meta.updatedAtColumn();
      if (updatedAt != null && !updateColumns.isEmpty() && !updateColumns.contains(updatedAt)) {
        List<String> copy = new ArrayList<>(updateColumns.size() + 1);
        copy.addAll(updateColumns);
        copy.add(updatedAt);
        effectiveUpdate = copy;
      }
    }
    Database db = DB.connection();
    List<Values> prepared = prepareBulkRows(db, meta, rows);
    return ModelQueryLog.table(db, meta.table()).upsert(prepared, uniqueBy, effectiveUpdate);
  }

  private static <T> List<Values> prepareBulkRows(
      Database db, ModelMeta<T> meta, List<Values> rows) {
    boolean uuid = meta.keyType() == KeyType.UUID;
    String key = meta.keyColumn();
    boolean customWrite = meta.hasCustomWrite();
    List<Values> prepared = new ArrayList<>(rows.size());
    for (Values input : rows) {
      for (int i = 0; i < input.size(); i++) {
        String col = input.column(i);
        requireColumn(meta, col);
        if (!uuid && col.equals(key)) {
          throw new IllegalArgumentException(
              meta.type().getSimpleName() + ": the key '" + key + "' is assigned by the database");
        }
      }
      List<String> missing = missing(input, meta.requiredColumns());
      if (!missing.isEmpty()) {
        throw new IllegalArgumentException(
            meta.type().getSimpleName() + ": bulk write needs a value for "
                + String.join(", ", missing));
      }
      Values withGen = withGenerated(db, meta, input);
      prepared.add(customWrite ? encodeValues(meta, withGen) : withGen);
    }
    return prepared;
  }

  /// Extracts the attributes of `model` for cloning, omitting the primary key, timestamps
  /// (`created_at`, `updated_at`), soft-delete column, and any `exceptColumns`.
  public static <T> Values replicateAttributes(T model, String... exceptColumns) {
    ModelMeta<T> meta = metaOf(model);
    for (String col : exceptColumns) {
      requireColumn(meta, col);
    }
    Values all = meta.values(model);
    String key = meta.keyColumn();
    String createdAt = meta.createdAtColumn();
    String updatedAt = meta.updatedAtColumn();
    String softDelete = meta.softDeleteColumn();
    String versionCol = meta.versionColumn();
    @Nullable Object[] pairs = new Object[all.size() * 2];
    int n = 0;
    for (int i = 0; i < all.size(); i++) {
      String col = all.column(i);
      if (col.equals(key)
          || col.equals(createdAt)
          || col.equals(updatedAt)
          || col.equals(softDelete)
          || col.equals(versionCol)
          || contains(exceptColumns, col)) {
        continue;
      }
      pairs[n++] = col;
      pairs[n++] = all.value(i);
    }
    return Values.of(Arrays.copyOf(pairs, n));
  }

  /// Persists a clone of `model` with a fresh primary key and timestamps, omitting `exceptColumns`.
  public static <T> T replicate(T model, String... exceptColumns) {
    return replicate(model, Values.of(), exceptColumns);
  }

  /// Persists a clone of `model` with `overrides` applied and `exceptColumns` omitted.
  public static <T> T replicate(T model, Values overrides, String... exceptColumns) {
    ModelMeta<T> meta = metaOf(model);
    return create(meta.type(), replicateAttributes(model, exceptColumns).with(overrides));
  }

  private static boolean contains(String[] array, String target) {
    for (String s : array) {
      if (s.equals(target)) {
        return true;
      }
    }
    return false;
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
    Database db = DB.connection();
    boolean suppress = eventsSuppressed();
    boolean hasHooks = !suppress && db.hooks().hasObservers(meta.type());
    Values effective = hasHooks ? db.hooks().beforeUpdate(meta.type(), model, values) : values;
    String versionCol = meta.versionColumn();
    for (int i = 0; i < effective.size(); i++) {
      String column = effective.column(i);
      requireColumn(meta, column);
      if (column.equals(meta.keyColumn())
          || column.equals(meta.createdAtColumn())
          || column.equals(versionCol)) {
        throw new IllegalArgumentException(
            meta.type().getSimpleName() + ": '" + column + "' cannot be updated");
      }
    }
    Object key = Keys.savedKey(meta, model, "update");
    T updated = model;
    @Nullable Object[] changes = new Object[effective.size() * 2 + 4];
    int n = 0;
    boolean raw = false;
    boolean customWrite = meta.hasCustomWrite();
    for (int i = 0; i < effective.size(); i++) {
      String column = effective.column(i);
      Object value = effective.value(i);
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
    String updatedAt = meta.updatedAtColumn();
    if (updatedAt != null && !effective.has(updatedAt)) {
      Instant now = now(db);
      updated = meta.with(updated, updatedAt, now);
      changes[n++] = updatedAt;
      changes[n++] = now;
    }
    if (versionCol != null) {
      long expectedVersion = currentVersion(meta, model, versionCol);
      long nextVersion = expectedVersion + 1;
      updated = meta.with(updated, versionCol, nextVersion);
      changes[n++] = versionCol;
      changes[n++] = nextVersion;
      writeVersionedRow(db, meta, key, versionCol, expectedVersion, Values.of(Arrays.copyOf(changes, n)));
    } else {
      writeRow(db, meta, key, Values.of(Arrays.copyOf(changes, n)));
    }
    T result = raw ? find(meta.type(), key) : updated;
    if (hasHooks) {
      db.hooks().afterUpdate(meta.type(), model, result);
    }
    if (!suppress && ModelEvents.isDispatcherBound()) {
      ModelEvents.dispatch(new ModelUpdated<>(model, result));
    }
    return result;
  }

  /// Writes every column of `model` except the key and `created_at`, refreshing `updated_at`,
  /// and returns the model with the new `updated_at`. [IllegalStateException] for a model
  /// that is not saved; [NotFoundException] when the row is gone.
  public static <T> T save(T model) {
    ModelMeta<T> meta = metaOf(model);
    Object key = Keys.savedKey(meta, model, "save");
    Database db = DB.connection();
    boolean suppress = eventsSuppressed();
    boolean hasHooks = !suppress && db.hooks().hasObservers(meta.type());
    if (hasHooks) {
      Values hookChanges = db.hooks().beforeUpdate(meta.type(), model, meta.values(model));
      T modified = model;
      for (int i = 0; i < hookChanges.size(); i++) {
        String col = hookChanges.column(i);
        if (!col.equals(meta.keyColumn()) && !col.equals(meta.createdAtColumn())) {
          modified = meta.with(modified, col, hookChanges.value(i));
        }
      }
      model = modified;
    }
    String updatedAt = meta.updatedAtColumn();
    String versionCol = meta.versionColumn();
    long expectedVersion = versionCol == null ? 0L : currentVersion(meta, model, versionCol);
    T saved = updatedAt == null ? model : meta.with(model, updatedAt, now(db));
    if (versionCol != null) {
      saved = meta.with(saved, versionCol, expectedVersion + 1);
    }
    boolean customWrite = meta.hasCustomWrite();
    ModelShape shape = ModelColumns.of(meta.type());
    String sql = versionCol == null ? shape.save(db.dialect()) : null;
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
      if (hasHooks) {
        db.hooks().afterUpdate(meta.type(), model, saved);
      }
      if (!suppress && ModelEvents.isDispatcherBound()) {
        ModelEvents.dispatch(new ModelUpdated<>(model, saved));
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
    Values toWrite = Values.of(Arrays.copyOf(pairs, n));
    if (versionCol != null) {
      writeVersionedRow(db, meta, key, versionCol, expectedVersion, toWrite);
    } else {
      writeRow(db, meta, key, toWrite);
    }
    if (hasHooks) {
      db.hooks().afterUpdate(meta.type(), model, saved);
    }
    if (!suppress && ModelEvents.isDispatcherBound()) {
      ModelEvents.dispatch(new ModelUpdated<>(model, saved));
    }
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
    String versionCol = meta.versionColumn();
    if (versionCol != null) {
      long expectedVersion = currentVersion(meta, model, versionCol);
      long nextVersion = expectedVersion + 1;
      updated = meta.with(updated, versionCol, nextVersion);
      set = set.with(versionCol, nextVersion);
      writeVersionedRow(db, meta, key, versionCol, expectedVersion, set);
    } else {
      writeRow(db, meta, key, set);
    }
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

  /// Reloads `type` by `id`, applies `mutate`, and calls [#update(Object, Values)], retrying up
  /// to `maxAttempts` times on [OptimisticLockException].
  public static <T> T updateWithRetry(
      Class<T> type, Object id, int maxAttempts, Function<T, Values> mutate) {
    if (maxAttempts < 1) {
      throw new IllegalArgumentException("maxAttempts must be at least 1, not " + maxAttempts);
    }
    for (int attempt = 1; ; attempt++) {
      T fresh = find(type, id);
      try {
        return update(fresh, mutate.apply(fresh));
      } catch (OptimisticLockException e) {
        if (attempt >= maxAttempts) {
          throw e;
        }
      }
    }
  }

  /// Runs `body` and retries up to `maxAttempts` times when [OptimisticLockException] is thrown.
  public static <R extends @Nullable Object> R retryOnConflict(
      int maxAttempts, Callable<R> body) throws Exception {
    if (maxAttempts < 1) {
      throw new IllegalArgumentException("maxAttempts must be at least 1, not " + maxAttempts);
    }
    for (int attempt = 1; ; attempt++) {
      try {
        return body.call();
      } catch (OptimisticLockException e) {
        if (attempt >= maxAttempts) {
          throw e;
        }
      }
    }
  }

  /// Weak HTTP `ETag` for a `@Version` model (`W/"<id>-v<version>"`).
  public static <T> String etag(T model) {
    ModelMeta<T> meta = metaOf(model);
    String versionCol = meta.versionColumn();
    if (versionCol == null) {
      throw new IllegalArgumentException(
          meta.type().getSimpleName() + " does not declare a @Version column");
    }
    Object key = Keys.savedKey(meta, model, "etag");
    long version = currentVersion(meta, model, versionCol);
    return "W/\"" + key + "-v" + version + "\"";
  }

  /// Returns `response` with the weak `ETag` header for `model` (`W/"<id>-v<version>"`).
  public static <T> Response withEtag(Response response, T model) {
    return response.withHeader("ETag", etag(model));
  }

  /// Verifies an incoming `If-Match` header against a `@Version` model, throwing
  /// [OptimisticLockException] (`409 Conflict`) when the header names a stale version.
  /// No-op when `If-Match` is absent or `*`.
  public static <T> void checkIfMatch(T model, Request request) {
    String ifMatch = request.header("If-Match");
    if (ifMatch == null || ifMatch.isBlank() || "*".equals(ifMatch.strip())) {
      return;
    }
    ModelMeta<T> meta = metaOf(model);
    String versionCol = meta.versionColumn();
    if (versionCol == null) {
      throw new IllegalArgumentException(
          meta.type().getSimpleName() + " does not declare a @Version column");
    }
    Object key = Keys.savedKey(meta, model, "checkIfMatch");
    long actual = currentVersion(meta, model, versionCol);
    long expected = parseIfMatchVersion(ifMatch, meta, key, actual);
    if (expected != actual) {
      throw new OptimisticLockException(meta.type(), key, expected);
    }
  }

  private static long parseIfMatchVersion(
      String raw, ModelMeta<?> meta, Object key, long actual) {
    String trimmed = raw.strip();
    if (trimmed.startsWith("W/") || trimmed.startsWith("w/")) {
      trimmed = trimmed.substring(2).strip();
    }
    if (trimmed.length() >= 2 && trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
      trimmed = trimmed.substring(1, trimmed.length() - 1);
    }
    int vIdx = trimmed.lastIndexOf("-v");
    String num = vIdx >= 0 ? trimmed.substring(vIdx + 2) : trimmed;
    try {
      return Long.parseLong(num);
    } catch (NumberFormatException e) {
      throw new OptimisticLockException(meta.type(), key, -1L);
    }
  }

  private static <T> long currentVersion(ModelMeta<T> meta, T model, String versionCol) {
    Object raw = meta.value(model, versionCol);
    if (raw instanceof Number n) {
      return n.longValue();
    }
    throw new IllegalStateException(
        meta.type().getSimpleName() + ": @Version column '" + versionCol + "' is not numeric");
  }

  /// `update table set … where key = ?`; [NotFoundException] when no row matched.
  private static <T> void writeRow(Database db, ModelMeta<T> meta, Object key, Values set) {
    Query query = ModelQueryLog.table(db, meta.table()).whereEq(meta.keyColumn(), key);
    if (query.update(set) == 0) {
      throw new NotFoundException();
    }
  }

  /// `update table set … where key = ? and version = ?`; throws [OptimisticLockException] if the
  /// row still exists with a different version, or [NotFoundException] if it was deleted.
  private static <T> void writeVersionedRow(
      Database db,
      ModelMeta<T> meta,
      Object key,
      String versionCol,
      long expectedVersion,
      Values set) {
    Query query = ModelQueryLog.table(db, meta.table())
        .whereEq(meta.keyColumn(), key)
        .whereEq(versionCol, expectedVersion);
    if (query.update(set) == 0) {
      if (db.table(meta.table()).whereEq(meta.keyColumn(), key).exists()) {
        throw new OptimisticLockException(meta.type(), key, expectedVersion);
      }
      throw new NotFoundException();
    }
  }

  // ---- Deleting & soft deletes -----------------------------------------------------------

  /// Deletes the row of `model`; for `@SoftDeletes` models, stamps the soft-delete column
  /// instead of issuing SQL `DELETE`. Returns whether a row was affected.
  public static <T> boolean delete(T model) {
    ModelMeta<T> meta = metaOf(model);
    Object key = Keys.savedKey(meta, model, "delete");
    Database db = DB.connection();
    boolean suppress = eventsSuppressed();
    boolean hasHooks = !suppress && db.hooks().hasObservers(meta.type());
    if (hasHooks) {
      db.hooks().beforeDelete(meta.type(), model);
    }
    String softDelete = meta.softDeleteColumn();
    String versionCol = meta.versionColumn();
    boolean deleted;
    T deletedModel = model;
    if (softDelete != null) {
      Instant now = now(db);
      Values set = Values.of(softDelete, now);
      deletedModel = meta.with(deletedModel, softDelete, now);
      String updatedAt = meta.updatedAtColumn();
      if (updatedAt != null) {
        set = set.with(updatedAt, now);
        deletedModel = meta.with(deletedModel, updatedAt, now);
      }
      Query q = ModelQueryLog.table(db, meta.table())
          .whereEq(meta.keyColumn(), key)
          .whereNull(softDelete);
      if (versionCol != null) {
        long expectedVersion = currentVersion(meta, model, versionCol);
        set = set.with(versionCol, expectedVersion + 1);
        deletedModel = meta.with(deletedModel, versionCol, expectedVersion + 1);
        q.whereEq(versionCol, expectedVersion);
        deleted = q.update(set) > 0;
        if (!deleted
            && db.table(meta.table()).whereEq(meta.keyColumn(), key).whereNull(softDelete).exists()) {
          throw new OptimisticLockException(meta.type(), key, expectedVersion);
        }
      } else {
        deleted = q.update(set) > 0;
      }
    } else if (versionCol != null) {
      long expectedVersion = currentVersion(meta, model, versionCol);
      deleted = ModelQueryLog.table(db, meta.table())
          .whereEq(meta.keyColumn(), key)
          .whereEq(versionCol, expectedVersion)
          .delete() > 0;
      if (!deleted && db.table(meta.table()).whereEq(meta.keyColumn(), key).exists()) {
        throw new OptimisticLockException(meta.type(), key, expectedVersion);
      }
    } else {
      // `table(…).whereEq(key column, key).delete()`, written once per model and dialect.
      String sql = ModelColumns.of(meta.type()).delete(db.dialect());
      ModelQueryLog.record(sql);
      deleted = db.exec(sql, key).rowsAffected() > 0;
    }
    if (deleted) {
      if (hasHooks) {
        db.hooks().afterDelete(meta.type(), deletedModel);
      }
      if (!suppress && ModelEvents.isDispatcherBound()) {
        ModelEvents.dispatch(new ModelDeleted<>(deletedModel));
      }
    }
    return deleted;
  }

  /// Permanently removes the row of `model` with SQL `DELETE`, even for `@SoftDeletes` models.
  public static <T> boolean forceDelete(T model) {
    ModelMeta<T> meta = metaOf(model);
    Object key = Keys.savedKey(meta, model, "forceDelete");
    Database db = DB.connection();
    boolean suppress = eventsSuppressed();
    boolean hasHooks = !suppress && db.hooks().hasObservers(meta.type());
    if (hasHooks) {
      db.hooks().beforeForceDelete(meta.type(), model);
    }
    String sql = ModelColumns.of(meta.type()).delete(db.dialect());
    ModelQueryLog.record(sql);
    boolean deleted = db.exec(sql, key).rowsAffected() > 0;
    if (deleted) {
      if (hasHooks) {
        db.hooks().afterForceDelete(meta.type(), model);
      }
      if (!suppress && ModelEvents.isDispatcherBound()) {
        ModelEvents.dispatch(new ModelForceDeleted<>(model));
      }
    }
    return deleted;
  }

  /// Restores a soft-deleted model by clearing its soft-delete column and refreshing `updated_at`.
  /// Throws [IllegalArgumentException] if the model does not use `@SoftDeletes`, or
  /// [NotFoundException] when the row is gone.
  public static <T> T restore(T model) {
    ModelMeta<T> meta = metaOf(model);
    String softDelete = meta.softDeleteColumn();
    if (softDelete == null) {
      throw new IllegalArgumentException(
          meta.type().getSimpleName() + " does not use @SoftDeletes");
    }
    Object key = Keys.savedKey(meta, model, "restore");
    Database db = DB.connection();
    boolean suppress = eventsSuppressed();
    boolean hasHooks = !suppress && db.hooks().hasObservers(meta.type());
    if (hasHooks) {
      db.hooks().beforeRestore(meta.type(), model);
    }
    Values set = Values.of(softDelete, null);
    T restored = meta.with(model, softDelete, null);
    String updatedAt = meta.updatedAtColumn();
    if (updatedAt != null) {
      Instant now = now(db);
      set = set.with(updatedAt, now);
      restored = meta.with(restored, updatedAt, now);
    }
    writeRow(db, meta, key, set);
    if (hasHooks) {
      db.hooks().afterRestore(meta.type(), restored);
    }
    if (!suppress && ModelEvents.isDispatcherBound()) {
      ModelEvents.dispatch(new ModelRestored<>(restored));
    }
    return restored;
  }

  /// Whether `model` uses `@SoftDeletes` and its soft-delete column is non-null.
  public static <T> boolean trashed(T model) {
    ModelMeta<T> meta = metaOf(model);
    String softDelete = meta.softDeleteColumn();
    return softDelete != null && meta.value(model, softDelete) != null;
  }

  /// Deletes the rows with these keys (soft-deleting for `@SoftDeletes` models); returns how
  /// many rows were affected.
  public static <T> long destroy(Class<T> type, Object... ids) {
    if (ids.length == 0) {
      return 0;
    }
    ModelMeta<T> meta = ModelMeta.of(type);
    if (meta.softDeleteColumn() != null) {
      long deleted = 0;
      for (List<Object> chunk : Keys.chunks(Arrays.asList(ids))) {
        deleted += query(type).whereIn(meta.keyColumn(), chunk).delete();
      }
      return deleted;
    }
    return forceDestroy(type, ids);
  }

  /// Permanently removes the rows with these keys via SQL `DELETE`, even for `@SoftDeletes` models.
  public static <T> long forceDestroy(Class<T> type, Object... ids) {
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

  /// Adds one pivot row linking `parent` to `childId` (key or model) with extra pivot column
  /// attributes.
  public static <T> void attach(
      T parent,
      String relation,
      Object childId,
      Map<String, ? extends @Nullable Object> pivotAttributes) {
    Pivots.attach(DB.connection(), parent, relation, childId, pivotAttributes);
  }

  /// Adds one pivot row linking `parent` to `childId` (key or model) with extra pivot column
  /// [Values].
  public static <T> void attach(
      T parent, String relation, Object childId, Values pivotAttributes) {
    Pivots.attach(DB.connection(), parent, relation, childId, valuesToMap(pivotAttributes));
  }

  /// Adds pivot rows for every entry in `childPivotAttributes` (key or model -> extra pivot column
  /// attributes).
  public static <T> void attach(
      T parent,
      String relation,
      Map<?, ? extends Map<String, ? extends @Nullable Object>> childPivotAttributes) {
    if (!childPivotAttributes.isEmpty()) {
      Pivots.attach(DB.connection(), parent, relation, childPivotAttributes);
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

  /// Makes the pivot rows of `parent` link exactly the keys in `childPivotAttributes`, writing
  /// extra pivot columns for newly attached rows and updating extra columns on existing rows.
  public static <T> Changes sync(
      T parent,
      String relation,
      Map<?, ? extends Map<String, ? extends @Nullable Object>> childPivotAttributes) {
    return Pivots.sync(DB.connection(), parent, relation, childPivotAttributes);
  }

  /// Attaches any missing `ids` without detaching existing pivot rows.
  public static <T> Changes syncWithoutDetaching(T parent, String relation, Collection<?> ids) {
    return Pivots.syncWithoutDetaching(DB.connection(), parent, relation, ids);
  }

  /// Attaches missing keys with their extra pivot columns and updates extra columns on existing
  /// keys without detaching other existing pivot rows.
  public static <T> Changes syncWithoutDetaching(
      T parent,
      String relation,
      Map<?, ? extends Map<String, ? extends @Nullable Object>> childPivotAttributes) {
    return Pivots.syncWithoutDetaching(DB.connection(), parent, relation, childPivotAttributes);
  }

  /// Updates extra pivot column attributes on the existing pivot row linking `parent` to
  /// `childId` (key or model). Returns how many rows were updated.
  public static <T> long updateExistingPivot(
      T parent,
      String relation,
      Object childId,
      Map<String, ? extends @Nullable Object> pivotAttributes) {
    return Pivots.updateExistingPivot(DB.connection(), parent, relation, childId, pivotAttributes);
  }

  /// Updates extra pivot column [Values] on the existing pivot row linking `parent` to `childId`.
  public static <T> long updateExistingPivot(
      T parent, String relation, Object childId, Values pivotAttributes) {
    return Pivots.updateExistingPivot(
        DB.connection(), parent, relation, childId, valuesToMap(pivotAttributes));
  }

  private static Map<String, @Nullable Object> valuesToMap(Values values) {
    Map<String, @Nullable Object> out = new LinkedHashMap<>(Math.max(4, values.size() * 2));
    for (int i = 0; i < values.size(); i++) {
      out.put(values.column(i), values.value(i));
    }
    return out;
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

  // ---- Related, Polymorphic, Has-Through, Of-Many & Pivot Queries ------------------------

  /// Returns a [ModelQuery] scoped to the models related to `parent` through `relationName`
  /// (`@HasOne`, `@HasMany`, `@BelongsToMany`, `@MorphOne`, `@MorphMany`, `@MorphToMany`,
  /// `@HasOneThrough`, or `@HasManyThrough`).
  public static <P, R> ModelQuery<R> related(P parent, String relationName, Class<R> relatedType) {
    ModelMeta<P> parentMeta = metaOf(parent);
    Relation rel = requireRelation(parentMeta, relationName);
    if (rel.related() != relatedType) {
      throw new IllegalArgumentException(
          "relation '" + relationName + "' targets " + rel.related().getSimpleName()
              + ", not " + relatedType.getSimpleName());
    }
    Object localVal = parentMeta.value(parent, rel.localKey());
    if (localVal == null) {
      throw new IllegalStateException("parent key '" + rel.localKey() + "' is null");
    }
    ModelMeta<R> relatedMeta = ModelMeta.of(relatedType);
    ModelQuery<R> q = query(relatedType);
    if (rel.kind().isPivot()) {
      String pivot = Objects.requireNonNull(rel.table());
      String pCol = Objects.requireNonNull(rel.parentColumn());
      String rCol = Objects.requireNonNull(rel.relatedColumn());
      q.query()
          .select(relatedMeta.table() + ".*")
          .join(pivot, pivot + "." + rCol, "=", relatedMeta.table() + "." + rel.relatedKey())
          .where(pivot + "." + pCol, "=", localVal);
      if (rel.kind() == RelationKind.MORPH_TO_MANY) {
        q.query()
            .whereEq(
                pivot + "." + Objects.requireNonNull(rel.morphTypeColumn()),
                rel.morphTypeValue());
      }
      return q;
    }
    if (rel.kind().isThrough()) {
      String throughTable = Objects.requireNonNull(rel.table());
      String firstKey = Objects.requireNonNull(rel.parentColumn());
      String secondLocalKey = Objects.requireNonNull(rel.relatedColumn());
      q.query()
          .select(relatedMeta.table() + ".*")
          .join(
              throughTable,
              throughTable + "." + secondLocalKey,
              "=",
              relatedMeta.table() + "." + rel.relatedKey())
          .where(throughTable + "." + firstKey, "=", localVal);
      Class<?> throughClass = rel.through();
      if (throughClass != null) {
        String throughSoftDelete = ModelMeta.of(throughClass).softDeleteColumn();
        if (throughSoftDelete != null) {
          q.query().whereNull(throughTable + "." + throughSoftDelete);
        }
      }
      return q;
    }
    if (rel.kind().isMorph()) {
      q.whereEq(Objects.requireNonNull(rel.morphTypeColumn()), rel.morphTypeValue());
    }
    return q.where(rel.relatedKey(), "=", localVal);
  }

  /// Creates a related child model for `parent` through `@HasOne`/`@HasMany` `relationName`,
  /// automatically populating the foreign key column from `parent`.
  public static <P, R> R createRelated(
      P parent, String relationName, Class<R> relatedType, Values values) {
    ModelMeta<P> parentMeta = metaOf(parent);
    Relation rel = requireRelation(parentMeta, relationName);
    if (rel.kind() != RelationKind.HAS_ONE && rel.kind() != RelationKind.HAS_MANY) {
      throw new IllegalArgumentException(
          "createRelated requires @HasOne or @HasMany, not " + rel.kind());
    }
    Object localVal = parentMeta.value(parent, rel.localKey());
    return create(relatedType, values.with(rel.relatedKey(), localVal));
  }

  /// Associates a `@BelongsTo` child model with `owner`, updating the child's foreign key.
  public static <C, O> C associate(C child, String relationName, O owner) {
    ModelMeta<C> childMeta = metaOf(child);
    ModelMeta<O> ownerMeta = metaOf(owner);
    Relation rel = requireRelation(childMeta, relationName);
    if (rel.kind() != RelationKind.BELONGS_TO) {
      throw new IllegalArgumentException("associate requires @BelongsTo, not " + rel.kind());
    }
    Object ownerVal = ownerMeta.value(owner, rel.relatedKey());
    return update(child, Values.of(rel.localKey(), ownerVal));
  }

  /// Dissociates a `@BelongsTo` child model by setting its foreign key column to `null`.
  public static <C> C dissociate(C child, String relationName) {
    ModelMeta<C> childMeta = metaOf(child);
    Relation rel = requireRelation(childMeta, relationName);
    if (rel.kind() != RelationKind.BELONGS_TO) {
      throw new IllegalArgumentException("dissociate requires @BelongsTo, not " + rel.kind());
    }
    return update(child, Values.of(rel.localKey(), null));
  }

  /// Polymorphic `morphMany` query returning related models matching `<morphName>_type` and
  /// `<morphName>_id` for `parent`.
  public static <P, R> ModelQuery<R> morphMany(
      P parent, Class<R> relatedType, String morphName, MorphMap morphMap) {
    ModelMeta<P> parentMeta = metaOf(parent);
    Object key = Keys.savedKey(parentMeta, parent, "query morphMany");
    String alias = morphMap.aliasFor(parentMeta.type());
    return query(relatedType)
        .where(morphName + "_type", "=", alias)
        .where(morphName + "_id", "=", key);
  }

  /// Polymorphic `morphOne` lookup returning the first matching model or `null`.
  public static <P, R> @Nullable R morphOne(
      P parent, Class<R> relatedType, String morphName, MorphMap morphMap) {
    return morphMany(parent, relatedType, morphName, morphMap).firstOrNull();
  }

  /// Creates a polymorphic child record automatically populating `<morphName>_type` and
  /// `<morphName>_id`.
  public static <P, R> R createMorph(
      P parent, Class<R> relatedType, String morphName, MorphMap morphMap, Values values) {
    ModelMeta<P> parentMeta = metaOf(parent);
    Object key = Keys.savedKey(parentMeta, parent, "createMorph");
    String alias = morphMap.aliasFor(parentMeta.type());
    return create(
        relatedType,
        values.with(morphName + "_type", alias).with(morphName + "_id", key));
  }

  /// Resolves the polymorphic owner of `child` from `<morphName>_type` and `<morphName>_id` using
  /// `morphMap`, returning `null` if unset or unknown.
  public static <C> @Nullable Object morphTo(C child, String morphName, MorphMap morphMap) {
    ModelMeta<C> meta = metaOf(child);
    Object typeObj = meta.value(child, morphName + "_type");
    Object idObj = meta.value(child, morphName + "_id");
    if (!(typeObj instanceof String alias) || idObj == null) {
      return null;
    }
    Class<?> targetType = morphMap.typeFor(alias);
    if (targetType == null) {
      return null;
    }
    return query(targetType).where(ModelMeta.of(targetType).keyColumn(), "=", idObj).firstOrNull();
  }

  /// `hasManyThrough` query from `parent` to `targetType` through intermediate model `throughType`
  /// (`throughTable.<firstKey> = parent.id` and `targetTable.<secondKey> = throughTable.id`).
  public static <P, R, I> ModelQuery<R> hasManyThrough(
      P parent,
      Class<R> targetType,
      Class<I> throughType,
      String firstKey,
      String secondKey) {
    ModelMeta<P> parentMeta = metaOf(parent);
    ModelMeta<I> throughMeta = ModelMeta.of(throughType);
    ModelMeta<R> targetMeta = ModelMeta.of(targetType);
    Object parentKey = Keys.savedKey(parentMeta, parent, "query hasManyThrough");
    ModelQuery<R> q = query(targetType);
    q.query()
        .select(targetMeta.table() + ".*")
        .join(
            throughMeta.table(),
            throughMeta.table() + "." + throughMeta.keyColumn(),
            "=",
            targetMeta.table() + "." + secondKey)
        .where(throughMeta.table() + "." + firstKey, "=", parentKey);
    return q;
  }

  /// `hasOneThrough` lookup returning the first related target model through `throughType` or `null`.
  public static <P, R, I> @Nullable R hasOneThrough(
      P parent,
      Class<R> targetType,
      Class<I> throughType,
      String firstKey,
      String secondKey) {
    return hasManyThrough(parent, targetType, throughType, firstKey, secondKey).firstOrNull();
  }

  /// `latestOfMany`: returns the single related row with the highest value in `orderColumn`.
  public static <P, R> @Nullable R latestOfMany(
      P parent, Class<R> relatedType, String foreignKey, String orderColumn) {
    ModelMeta<P> parentMeta = metaOf(parent);
    Object key = Keys.savedKey(parentMeta, parent, "query latestOfMany");
    return query(relatedType).where(foreignKey, "=", key).orderByDesc(orderColumn).firstOrNull();
  }

  /// `oldestOfMany`: returns the single related row with the lowest value in `orderColumn`.
  public static <P, R> @Nullable R oldestOfMany(
      P parent, Class<R> relatedType, String foreignKey, String orderColumn) {
    ModelMeta<P> parentMeta = metaOf(parent);
    Object key = Keys.savedKey(parentMeta, parent, "query oldestOfMany");
    return query(relatedType).where(foreignKey, "=", key).orderBy(orderColumn).firstOrNull();
  }

  /// Polymorphic many-to-many query (`morphToMany`) joining `pivotTable` on `<morphName>_type`,
  /// `<morphName>_id`, and the default related pivot key (`<snake(relatedType)>_id`).
  public static <P, R> ModelQuery<R> morphToMany(
      P parent, Class<R> relatedType, String morphName, String pivotTable, MorphMap morphMap) {
    return morphToMany(
        parent,
        relatedType,
        morphName,
        pivotTable,
        AdvancedRelations.defaultPivotColumn(relatedType),
        morphMap);
  }

  /// Polymorphic many-to-many query (`morphToMany`) with an explicit `relatedPivotKey`.
  public static <P, R> ModelQuery<R> morphToMany(
      P parent,
      Class<R> relatedType,
      String morphName,
      String pivotTable,
      String relatedPivotKey,
      MorphMap morphMap) {
    return AdvancedRelations.morphToMany(
        DB.connection(), parent, relatedType, morphName, pivotTable, relatedPivotKey, morphMap);
  }

  /// Inverse polymorphic many-to-many query (`morphedByMany`), finding all `relatedType` models
  /// tagged with `parent` through `pivotTable` using `<snake(parent)>_id`.
  public static <P, R> ModelQuery<R> morphedByMany(
      P parent, Class<R> relatedType, String morphName, String pivotTable, MorphMap morphMap) {
    return morphedByMany(
        parent,
        relatedType,
        morphName,
        pivotTable,
        AdvancedRelations.defaultPivotColumn(parent.getClass()),
        morphMap);
  }

  /// Inverse polymorphic many-to-many query (`morphedByMany`) with an explicit `foreignPivotKey`.
  public static <P, R> ModelQuery<R> morphedByMany(
      P parent,
      Class<R> relatedType,
      String morphName,
      String pivotTable,
      String foreignPivotKey,
      MorphMap morphMap) {
    return AdvancedRelations.morphedByMany(
        DB.connection(), parent, relatedType, morphName, pivotTable, foreignPivotKey, morphMap);
  }

  /// Attaches `ids` (keys or models of `relatedType`) to `parent` in a morph pivot table.
  public static <P, R> void attachMorph(
      P parent,
      Class<R> relatedType,
      String morphName,
      String pivotTable,
      MorphMap morphMap,
      Object... ids) {
    attachMorph(
        parent,
        relatedType,
        morphName,
        pivotTable,
        AdvancedRelations.defaultPivotColumn(relatedType),
        morphMap,
        Arrays.asList(ids));
  }

  /// Attaches `ids` (keys or models) to `parent` in a morph pivot table with an explicit
  /// `relatedPivotKey`.
  public static <P, R> void attachMorph(
      P parent,
      Class<R> relatedType,
      String morphName,
      String pivotTable,
      String relatedPivotKey,
      MorphMap morphMap,
      Collection<?> ids) {
    AdvancedRelations.attachMorph(
        DB.connection(), parent, relatedType, morphName, pivotTable, relatedPivotKey, morphMap,
        ids);
  }

  /// Attaches one `childId` (key or model) to `parent` in a morph pivot table with extra pivot
  /// column attributes.
  public static <P, R> void attachMorph(
      P parent,
      Class<R> relatedType,
      String morphName,
      String pivotTable,
      MorphMap morphMap,
      Object childId,
      Map<String, ? extends @Nullable Object> pivotAttributes) {
    attachMorph(
        parent,
        relatedType,
        morphName,
        pivotTable,
        AdvancedRelations.defaultPivotColumn(relatedType),
        morphMap,
        childId,
        pivotAttributes);
  }

  /// Attaches one `childId` (key or model) to `parent` in a morph pivot table with an explicit
  /// `relatedPivotKey` and extra pivot column attributes.
  public static <P, R> void attachMorph(
      P parent,
      Class<R> relatedType,
      String morphName,
      String pivotTable,
      String relatedPivotKey,
      MorphMap morphMap,
      Object childId,
      Map<String, ? extends @Nullable Object> pivotAttributes) {
    AdvancedRelations.attachMorph(
        DB.connection(),
        parent,
        relatedType,
        morphName,
        pivotTable,
        relatedPivotKey,
        morphMap,
        childId,
        pivotAttributes);
  }

  /// Detaches `ids` (or all morph pivot rows for `parent` when empty) from `pivotTable`; returns
  /// how many rows were removed.
  public static <P, R> long detachMorph(
      P parent,
      Class<R> relatedType,
      String morphName,
      String pivotTable,
      MorphMap morphMap,
      Object... ids) {
    return detachMorph(
        parent,
        relatedType,
        morphName,
        pivotTable,
        AdvancedRelations.defaultPivotColumn(relatedType),
        morphMap,
        Arrays.asList(ids));
  }

  /// Detaches `ids` (or all rows when empty) from `pivotTable` using an explicit
  /// `relatedPivotKey`.
  public static <P, R> long detachMorph(
      P parent,
      Class<R> relatedType,
      String morphName,
      String pivotTable,
      String relatedPivotKey,
      MorphMap morphMap,
      Collection<?> ids) {
    return AdvancedRelations.detachMorph(
        DB.connection(), parent, relatedType, morphName, pivotTable, relatedPivotKey, morphMap,
        ids);
  }

  /// Synchronizes `parent`'s morph pivot rows in `pivotTable` to match exactly `ids`, in one
  /// transaction.
  public static <P, R> Changes syncMorph(
      P parent,
      Class<R> relatedType,
      String morphName,
      String pivotTable,
      MorphMap morphMap,
      Collection<?> ids) {
    return syncMorph(
        parent,
        relatedType,
        morphName,
        pivotTable,
        AdvancedRelations.defaultPivotColumn(relatedType),
        morphMap,
        ids);
  }

  /// Synchronizes `parent`'s morph pivot rows in `pivotTable` using an explicit `relatedPivotKey`.
  public static <P, R> Changes syncMorph(
      P parent,
      Class<R> relatedType,
      String morphName,
      String pivotTable,
      String relatedPivotKey,
      MorphMap morphMap,
      Collection<?> ids) {
    return AdvancedRelations.syncMorph(
        DB.connection(), parent, relatedType, morphName, pivotTable, relatedPivotKey, morphMap,
        ids, true);
  }

  /// Attaches any missing `ids` in `pivotTable` for `parent` without detaching existing rows.
  public static <P, R> Changes syncMorphWithoutDetaching(
      P parent,
      Class<R> relatedType,
      String morphName,
      String pivotTable,
      MorphMap morphMap,
      Collection<?> ids) {
    return syncMorphWithoutDetaching(
        parent,
        relatedType,
        morphName,
        pivotTable,
        AdvancedRelations.defaultPivotColumn(relatedType),
        morphMap,
        ids);
  }

  /// Attaches any missing `ids` in `pivotTable` without detaching existing rows, using an explicit
  /// `relatedPivotKey`.
  public static <P, R> Changes syncMorphWithoutDetaching(
      P parent,
      Class<R> relatedType,
      String morphName,
      String pivotTable,
      String relatedPivotKey,
      MorphMap morphMap,
      Collection<?> ids) {
    return AdvancedRelations.syncMorph(
        DB.connection(), parent, relatedType, morphName, pivotTable, relatedPivotKey, morphMap,
        ids, false);
  }

  /// Loads `morphToMany` rows together with extra `pivotColumns` from `pivotTable` wrapped in
  /// [WithPivot].
  public static <P, R> List<WithPivot<R>> morphPivots(
      P parent,
      Class<R> relatedType,
      String morphName,
      String pivotTable,
      MorphMap morphMap,
      String... pivotColumns) {
    return morphPivots(
        parent,
        relatedType,
        morphName,
        pivotTable,
        AdvancedRelations.defaultPivotColumn(relatedType),
        morphMap,
        pivotColumns);
  }

  /// Loads `morphToMany` rows together with extra `pivotColumns` from `pivotTable` using an
  /// explicit `relatedPivotKey`, wrapped in [WithPivot].
  public static <P, R> List<WithPivot<R>> morphPivots(
      P parent,
      Class<R> relatedType,
      String morphName,
      String pivotTable,
      String relatedPivotKey,
      MorphMap morphMap,
      String... pivotColumns) {
    return AdvancedRelations.morphPivots(
        DB.connection(),
        parent,
        relatedType,
        morphName,
        pivotTable,
        relatedPivotKey,
        morphMap,
        pivotColumns);
  }

  /// Batch eager-loads `morphMany` children for `parents` in one `WHERE ... IN (...)` query,
  /// returning a map from parent primary key to its list of related models.
  public static <P, R> Map<Object, List<R>> loadMorphMany(
      List<P> parents, Class<R> relatedType, String morphName, MorphMap morphMap) {
    return AdvancedRelations.loadMorphMany(
        DB.connection(), parents, relatedType, morphName, morphMap, null);
  }

  /// Batch eager-loads `morphMany` children for `parents` with a query constraint.
  public static <P, R> Map<Object, List<R>> loadMorphMany(
      List<P> parents,
      Class<R> relatedType,
      String morphName,
      MorphMap morphMap,
      UnaryOperator<ModelQuery<R>> constraint) {
    return AdvancedRelations.loadMorphMany(
        DB.connection(), parents, relatedType, morphName, morphMap, constraint);
  }

  /// Batch eager-loads `morphOne` children for `parents` in one query, keyed by parent primary key.
  public static <P, R> Map<Object, R> loadMorphOne(
      List<P> parents, Class<R> relatedType, String morphName, MorphMap morphMap) {
    return AdvancedRelations.loadMorphOne(
        DB.connection(), parents, relatedType, morphName, morphMap);
  }

  /// Batch eager-loads `morphToMany` related models for `parents` in one query, keyed by parent
  /// primary key.
  public static <P, R> Map<Object, List<R>> loadMorphToMany(
      List<P> parents,
      Class<R> relatedType,
      String morphName,
      String pivotTable,
      MorphMap morphMap) {
    return loadMorphToMany(
        parents,
        relatedType,
        morphName,
        pivotTable,
        AdvancedRelations.defaultPivotColumn(relatedType),
        morphMap);
  }

  /// Batch eager-loads `morphToMany` related models for `parents` with an explicit
  /// `relatedPivotKey`.
  public static <P, R> Map<Object, List<R>> loadMorphToMany(
      List<P> parents,
      Class<R> relatedType,
      String morphName,
      String pivotTable,
      String relatedPivotKey,
      MorphMap morphMap) {
    return AdvancedRelations.loadMorphToMany(
        DB.connection(), parents, relatedType, morphName, pivotTable, relatedPivotKey, morphMap,
        null);
  }

  /// Batch eager-loads `morphToMany` related models for `parents` with an explicit
  /// `relatedPivotKey` and query constraint.
  public static <P, R> Map<Object, List<R>> loadMorphToMany(
      List<P> parents,
      Class<R> relatedType,
      String morphName,
      String pivotTable,
      String relatedPivotKey,
      MorphMap morphMap,
      UnaryOperator<ModelQuery<R>> constraint) {
    return AdvancedRelations.loadMorphToMany(
        DB.connection(), parents, relatedType, morphName, pivotTable, relatedPivotKey, morphMap,
        constraint);
  }

  /// Batch eager-loads `hasManyThrough` target models for `parents` in one query, keyed by parent
  /// primary key.
  public static <P, R, I> Map<Object, List<R>> loadHasManyThrough(
      List<P> parents,
      Class<R> targetType,
      Class<I> throughType,
      String firstKey,
      String secondKey) {
    return AdvancedRelations.loadHasManyThrough(
        DB.connection(), parents, targetType, throughType, firstKey, secondKey, null);
  }

  /// Batch eager-loads `hasManyThrough` target models for `parents` with a query constraint.
  public static <P, R, I> Map<Object, List<R>> loadHasManyThrough(
      List<P> parents,
      Class<R> targetType,
      Class<I> throughType,
      String firstKey,
      String secondKey,
      UnaryOperator<ModelQuery<R>> constraint) {
    return AdvancedRelations.loadHasManyThrough(
        DB.connection(), parents, targetType, throughType, firstKey, secondKey, constraint);
  }

  /// Batch eager-loads `hasOneThrough` target models for `parents` in one query, keyed by parent
  /// primary key.
  public static <P, R, I> Map<Object, R> loadHasOneThrough(
      List<P> parents,
      Class<R> targetType,
      Class<I> throughType,
      String firstKey,
      String secondKey) {
    return AdvancedRelations.loadHasOneThrough(
        DB.connection(), parents, targetType, throughType, firstKey, secondKey);
  }

  /// Batch eager-loads the single latest related model per parent (by highest `orderColumn`) in
  /// one window-function query, keyed by parent primary key.
  public static <P, R> Map<Object, R> loadLatestOfMany(
      List<P> parents, Class<R> relatedType, String foreignKey, String orderColumn) {
    return AdvancedRelations.loadOfMany(
        DB.connection(), parents, relatedType, foreignKey, orderColumn, true);
  }

  /// Batch eager-loads the single oldest related model per parent (by lowest `orderColumn`) in
  /// one window-function query, keyed by parent primary key.
  public static <P, R> Map<Object, R> loadOldestOfMany(
      List<P> parents, Class<R> relatedType, String foreignKey, String orderColumn) {
    return AdvancedRelations.loadOfMany(
        DB.connection(), parents, relatedType, foreignKey, orderColumn, false);
  }

  /// Loads a `@BelongsToMany` or `@MorphToMany` relationship together with extra `pivotColumns`
  /// from the pivot table wrapped in [WithPivot].
  public static <P, R> List<WithPivot<R>> pivots(
      P parent, String relationName, Class<R> relatedType, String... pivotColumns) {
    ModelMeta<P> parentMeta = metaOf(parent);
    Relation rel = requireRelation(parentMeta, relationName);
    if (!rel.kind().isPivot()) {
      throw new IllegalArgumentException(
          "pivots requires @BelongsToMany or @MorphToMany, not " + rel.kind());
    }
    ModelMeta<R> relatedMeta = ModelMeta.of(relatedType);
    Object localVal = Keys.savedKey(parentMeta, parent, "load pivots");
    String pivot = Objects.requireNonNull(rel.table());
    String pCol = Objects.requireNonNull(rel.parentColumn());
    String rCol = Objects.requireNonNull(rel.relatedColumn());

    List<String> selectCols = new ArrayList<>();
    for (String col : relatedMeta.columns()) {
      selectCols.add(relatedMeta.table() + "." + col);
    }
    for (String pc : pivotColumns) {
      Identifiers.check(pc);
      selectCols.add(pivot + "." + pc + " as __pivot_" + pc);
    }

    Query q =
        ModelQueryLog.table(DB.connection(), relatedMeta.table())
            .select(selectCols.toArray(new String[0]))
            .join(pivot, pivot + "." + rCol, "=", relatedMeta.table() + "." + rel.relatedKey())
            .where(pivot + "." + pCol, "=", localVal);
    if (rel.kind() == RelationKind.MORPH_TO_MANY) {
      q.whereEq(pivot + "." + Objects.requireNonNull(rel.morphTypeColumn()), rel.morphTypeValue());
    }
    List<Row> rows = q.get(Row.class);
    List<WithPivot<R>> result = new ArrayList<>(rows.size());
    for (Row row : rows) {
      R model = relatedMeta.map(row);
      Map<String, @Nullable Object> pv = new LinkedHashMap<>(pivotColumns.length * 2);
      for (String pc : pivotColumns) {
        pv.put(pc, row.object("__pivot_" + pc));
      }
      result.add(new WithPivot<>(model, pv));
    }
    return result;
  }

  private static Relation requireRelation(ModelMeta<?> meta, String name) {
    Relation rel = meta.relation(name);
    if (rel == null) {
      throw new IllegalArgumentException(
          meta.type().getSimpleName() + " has no relationship '" + name + "'");
    }
    return rel;
  }

  /// The database clock truncated to the database's configured [dev.tarva.database.TimePrecision].
  static Instant now(Database db) {
    return db.now();
  }
}
