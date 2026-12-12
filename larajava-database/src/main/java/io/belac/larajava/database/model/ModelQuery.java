package io.belac.larajava.database.model;

import io.belac.larajava.database.Database;
import io.belac.larajava.database.MultipleRowsException;
import io.belac.larajava.database.NotFoundException;
import io.belac.larajava.database.RowMapper;
import io.belac.larajava.database.Values;
import io.belac.larajava.database.pagination.Page;
import io.belac.larajava.database.pagination.Paginator;
import io.belac.larajava.database.pagination.SimplePaginator;
import io.belac.larajava.database.query.Query;
import io.belac.larajava.database.query.Sql;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/// A query for one model, from [Models#query(Class)]: the query builder's methods, with every
/// column checked against the model and every row returned as a model.
///
/// ```java
/// List<Post> posts = Models.query(Post.class)
///     .whereNotNull(Post_.PUBLISHED_AT)
///     .latest(Post_.PUBLISHED_AT)
///     .limit(10)
///     .with("user", "comments.writer")
///     .withCount("comments")
///     .get();
/// ```
///
/// A column is a column name of the model (`published_at`) or `table.column` of its table; an
/// unknown one is an [IllegalArgumentException] naming the model, thrown at the call, before
/// any SQL runs. Joins and [#whereColumn] also take `table.column` of other tables, unchecked.
/// The `…Raw` methods are not checked; never build their SQL from user input.
///
/// The query always selects every column of the model, as `table.column`, so joins do not
/// disturb mapping; choosing columns is not supported. A query is a mutable builder for one
/// thread, like [Query].
public final class ModelQuery<T> {

  private static final @Nullable Object[] NO_ARGS = {};

  private final ModelMeta<T> meta;
  private final ModelShape shape;
  private final Database db;
  private final Query query;
  private @Nullable List<EagerPath> eager;
  private @Nullable List<String> counts;
  private boolean limited;

  /// A query on the model's table selecting its columns.
  ModelQuery(ModelMeta<T> meta, Database db) {
    this(meta, db, ModelQueryLog.table(db, meta.table()));
    // The select list `select(shape.qualified())` would write, quoted once per model.
    query.selectRaw(shape.select(db.dialect()), NO_ARGS);
  }

  /// A query selecting the model's columns and one more (`post_tag.post_id as key`).
  ModelQuery(ModelMeta<T> meta, Database db, String extraColumn) {
    this(meta, db, ModelQueryLog.table(db, meta.table()));
    String[] model = shape.qualified();
    String[] select = Arrays.copyOf(model, model.length + 1);
    select[model.length] = extraColumn;
    query.select(select);
  }

  /// A query over `query`, which the caller has set up (a where group shares its parent's).
  private ModelQuery(ModelMeta<T> meta, Database db, Query query) {
    this.meta = meta;
    this.shape = ModelColumns.of(meta.type());
    this.db = db;
    this.query = query;
  }

  /// The model's metadata.
  public ModelMeta<T> meta() {
    return meta;
  }

  // ---- Where -----------------------------------------------------------------------------

  /// Applies a compile-time typed [Predicate] tree (e.g. `Post_.title.startsWith("Hello").and(Post_.votes.gt(5L))`).
  public ModelQuery<T> where(Predicate<T> predicate) {
    Predicates.apply(this, predicate, db.clock());
    return this;
  }

  /// Alias for [#where(Predicate)], matching Laravel Rust's `filter(...)`.
  public ModelQuery<T> filter(Predicate<T> predicate) {
    return where(predicate);
  }

  /// `column operator ?`; see [Query#where(String, String, Object)].
  public ModelQuery<T> where(String column, String operator, @Nullable Object value) {
    query.where(column(column), operator, value);
    return this;
  }

  /// [#where] joined with `or`.
  public ModelQuery<T> orWhere(String column, String operator, @Nullable Object value) {
    query.orWhere(column(column), operator, value);
    return this;
  }

  /// `column = ?`; a null value means `is null`.
  public ModelQuery<T> whereEq(String column, @Nullable Object value) {
    query.whereEq(column(column), value);
    return this;
  }

  /// `column != ?`; a null value means `is not null`.
  public ModelQuery<T> whereNe(String column, @Nullable Object value) {
    query.whereNe(column(column), value);
    return this;
  }

  /// `column < ?`.
  public ModelQuery<T> whereLt(String column, @Nullable Object value) {
    query.whereLt(column(column), value);
    return this;
  }

  /// `column <= ?`.
  public ModelQuery<T> whereLe(String column, @Nullable Object value) {
    query.whereLe(column(column), value);
    return this;
  }

  /// `column > ?`.
  public ModelQuery<T> whereGt(String column, @Nullable Object value) {
    query.whereGt(column(column), value);
    return this;
  }

  /// `column >= ?`.
  public ModelQuery<T> whereGe(String column, @Nullable Object value) {
    query.whereGe(column(column), value);
    return this;
  }

  /// `or column = ?`.
  public ModelQuery<T> orWhereEq(String column, @Nullable Object value) {
    query.orWhereEq(column(column), value);
    return this;
  }

  /// `or column != ?`.
  public ModelQuery<T> orWhereNe(String column, @Nullable Object value) {
    query.orWhereNe(column(column), value);
    return this;
  }

  /// `or column < ?`.
  public ModelQuery<T> orWhereLt(String column, @Nullable Object value) {
    query.orWhereLt(column(column), value);
    return this;
  }

  /// `or column <= ?`.
  public ModelQuery<T> orWhereLe(String column, @Nullable Object value) {
    query.orWhereLe(column(column), value);
    return this;
  }

  /// `or column > ?`.
  public ModelQuery<T> orWhereGt(String column, @Nullable Object value) {
    query.orWhereGt(column(column), value);
    return this;
  }

  /// `or column >= ?`.
  public ModelQuery<T> orWhereGe(String column, @Nullable Object value) {
    query.orWhereGe(column(column), value);
    return this;
  }

  /// `column like pattern`, ignoring case.
  public ModelQuery<T> whereLike(String column, String pattern) {
    query.whereLike(column(column), pattern);
    return this;
  }

  /// `column like pattern`; see [Query#whereLike(String, String, boolean)].
  public ModelQuery<T> whereLike(String column, String pattern, boolean caseSensitive) {
    query.whereLike(column(column), pattern, caseSensitive);
    return this;
  }

  /// `column not like pattern`, ignoring case.
  public ModelQuery<T> whereNotLike(String column, String pattern) {
    query.whereNotLike(column(column), pattern);
    return this;
  }

  /// `column not like pattern`, matching case or not as asked.
  public ModelQuery<T> whereNotLike(String column, String pattern, boolean caseSensitive) {
    query.whereNotLike(column(column), pattern, caseSensitive);
    return this;
  }

  /// `column is null`.
  public ModelQuery<T> whereNull(String column) {
    query.whereNull(column(column));
    return this;
  }

  /// `column is not null`.
  public ModelQuery<T> whereNotNull(String column) {
    query.whereNotNull(column(column));
    return this;
  }

  /// `column in (…)`; an empty collection matches no rows.
  public ModelQuery<T> whereIn(String column, Collection<?> values) {
    query.whereIn(column(column), values);
    return this;
  }

  /// `column not in (…)`; an empty collection matches every row.
  public ModelQuery<T> whereNotIn(String column, Collection<?> values) {
    query.whereNotIn(column(column), values);
    return this;
  }

  /// `column between ? and ?`.
  public ModelQuery<T> whereBetween(String column, @Nullable Object low, @Nullable Object high) {
    query.whereBetween(column(column), low, high);
    return this;
  }

  /// Compares two columns. Either may be `table.column` of a joined table, unchecked.
  public ModelQuery<T> whereColumn(String first, String operator, String second) {
    query.whereColumn(anyColumn(first), operator, anyColumn(second));
    return this;
  }

  /// Conditions in parentheses, joined with `and`. Only the group's where conditions are used.
  public ModelQuery<T> whereGroup(Consumer<ModelQuery<T>> group) {
    query.whereGroup(nested -> group.accept(new ModelQuery<>(meta, db, nested)));
    return this;
  }

  /// [#whereGroup] joined with `or`.
  public ModelQuery<T> orWhereGroup(Consumer<ModelQuery<T>> group) {
    query.orWhereGroup(nested -> group.accept(new ModelQuery<>(meta, db, nested)));
    return this;
  }

  /// A raw condition with its own `?` values; its columns are not checked.
  public ModelQuery<T> whereRaw(String sql, @Nullable Object... args) {
    query.whereRaw(sql, args);
    return this;
  }

  /// [#whereRaw] joined with `or`.
  public ModelQuery<T> orWhereRaw(String sql, @Nullable Object... args) {
    query.orWhereRaw(sql, args);
    return this;
  }

  /// Applies `then` only when `condition` is true.
  public ModelQuery<T> when(boolean condition, UnaryOperator<ModelQuery<T>> then) {
    return condition ? then.apply(this) : this;
  }

  /// Applies a reusable query function, such as `Post::published` declared as
  /// `static ModelQuery<Post> published(ModelQuery<Post> q)`.
  public ModelQuery<T> scope(UnaryOperator<ModelQuery<T>> scope) {
    return scope.apply(this);
  }

  // ---- Order and limit -------------------------------------------------------------------

  /// Orders by a compile-time typed [ColumnOrder] (e.g. `Post_.publishedAt.desc()`).
  public ModelQuery<T> orderBy(ColumnOrder<T> order) {
    return order.ascending() ? orderBy(order.column()) : orderByDesc(order.column());
  }

  /// Ascending by `column`.
  public ModelQuery<T> orderBy(String column) {
    query.orderBy(column(column));
    return this;
  }

  /// Descending by `column`.
  public ModelQuery<T> orderByDesc(String column) {
    query.orderByDesc(column(column));
    return this;
  }

  /// Newest first by the model's `createdAt` column.
  public ModelQuery<T> latest() {
    return latest(createdAt());
  }

  /// Newest first by `column`.
  public ModelQuery<T> latest(String column) {
    query.latest(column(column));
    return this;
  }

  /// Oldest first by the model's `createdAt` column.
  public ModelQuery<T> oldest() {
    return oldest(createdAt());
  }

  /// Oldest first by `column`.
  public ModelQuery<T> oldest(String column) {
    query.oldest(column(column));
    return this;
  }

  /// A random order.
  public ModelQuery<T> inRandomOrder() {
    query.inRandomOrder();
    return this;
  }

  /// A raw order expression with its own `?` values; not checked.
  public ModelQuery<T> orderByRaw(String sql, @Nullable Object... args) {
    query.orderByRaw(sql, args);
    return this;
  }

  /// Removes every order added so far.
  public ModelQuery<T> reorder() {
    query.reorder();
    return this;
  }

  /// At most `n` rows.
  public ModelQuery<T> limit(int n) {
    query.limit(n);
    limited = true;
    return this;
  }

  /// Skips the first `n` rows.
  public ModelQuery<T> offset(int n) {
    query.offset(n);
    return this;
  }

  /// Page `page` (from 1) of `perPage` rows.
  public ModelQuery<T> forPage(int page, int perPage) {
    query.forPage(page, perPage);
    limited = true;
    return this;
  }

  // ---- Joins and locks -------------------------------------------------------------------

  /// `inner join table on first operator second`. A column of this model is checked; a
  /// `table.column` of another table is not.
  public ModelQuery<T> join(String table, String first, String operator, String second) {
    query.join(table, anyColumn(first), operator, anyColumn(second));
    return this;
  }

  /// `left join table on first operator second`, checked as [#join] is.
  public ModelQuery<T> leftJoin(String table, String first, String operator, String second) {
    query.leftJoin(table, anyColumn(first), operator, anyColumn(second));
    return this;
  }

  /// `for update`, inside a transaction; ignored on SQLite.
  public ModelQuery<T> lockForUpdate() {
    query.lockForUpdate();
    return this;
  }

  /// `for share`; ignored on SQLite.
  public ModelQuery<T> sharedLock() {
    query.sharedLock();
    return this;
  }

  // ---- Eager loading ---------------------------------------------------------------------

  /// Loads relationships with the result, one query per relationship level whatever the
  /// number of rows: `with("user", "comments.writer")`. Paths sharing a prefix load it once.
  /// An unknown relationship is an [IllegalArgumentException] naming the model and the path.
  public ModelQuery<T> with(String... paths) {
    List<EagerPath> roots = eagerRoots();
    for (String path : paths) {
      EagerPath.add(roots, meta, path);
    }
    return this;
  }

  /// Loads `relation` (a path; the constraint applies to its last relationship) with its query
  /// constrained: `withQuery("posts", q -> q.whereNotNull("published_at").latest("published_at"))`.
  /// The order applies within each parent's list. The constraint's conditions are added with
  /// `and` after the key condition: put `or` conditions in a [#whereGroup]. A limit in the
  /// constraint is not supported ([UnsupportedOperationException]), since it would apply to
  /// all parents together rather than to each.
  public ModelQuery<T> withQuery(String relation, UnaryOperator<ModelQuery<?>> constrain) {
    EagerPath node = EagerPath.add(eagerRoots(), meta, relation);
    ModelQuery<?> probe = constrain.apply(new ModelQuery<>(ModelMeta.of(node.relation.related()), db));
    if (probe.limited) {
      throw new UnsupportedOperationException(
          "withQuery('" + relation + "'): a limit or page inside an eager-load constraint is "
              + "not supported; it would limit the rows of all parents together");
    }
    node.constraint = constrain;
    return this;
  }

  /// Fills the [Count] component of each relationship with its number of rows, one grouped
  /// query per relationship. The model needs a `@Count("relation")` component; otherwise
  /// [IllegalArgumentException].
  public ModelQuery<T> withCount(String... relations) {
    List<String> list = counts;
    if (list == null) {
      list = new ArrayList<>(relations.length);
      counts = list;
    }
    for (String relation : relations) {
      EagerLoader.checkCount(meta, relation);
      if (!list.contains(relation)) {
        list.add(relation);
      }
    }
    return this;
  }

  private List<EagerPath> eagerRoots() {
    List<EagerPath> roots = eager;
    if (roots == null) {
      roots = new ArrayList<>(2);
      eager = roots;
    }
    return roots;
  }

  // ---- Read ------------------------------------------------------------------------------

  /// Every matching model, with its eager loads; an empty list when none match.
  public List<T> get() {
    return fetch(meta);
  }

  /// The first model; [NotFoundException] (a 404 in a handler) when there is none.
  public T first() {
    return loaded(query.first(meta));
  }

  /// The model with this key (in the model's key column, whatever its name or type);
  /// [NotFoundException] when there is none.
  public T find(Object id) {
    query.whereEq(qualified(meta.keyColumn()), id);
    return first();
  }

  /// The only matching model: [NotFoundException] when there is none,
  /// [MultipleRowsException] when there are several.
  public T sole() {
    return loaded(query.sole(meta));
  }

  /// One column of every matching row.
  public <V> List<V> pluck(Class<V> type, String column) {
    return query.pluck(type, column(column));
  }

  /// One typed column of every matching row (e.g. `pluck(Post_.title)`).
  public <V> List<V> pluck(TypedColumn<T, V> column) {
    return query.pluck(column.type(), column(column.name()));
  }

  /// One column of the first matching row; [NotFoundException] when there is none.
  public <V> V value(Class<V> type, String column) {
    return query.value(type, column(column));
  }

  /// One typed column of the first matching row; [NotFoundException] when there is none.
  public <V> V value(TypedColumn<T, V> column) {
    return query.value(column.type(), column(column.name()));
  }

  /// The number of matching rows.
  public long count() {
    return query.count();
  }

  /// Whether any row matches.
  public boolean exists() {
    return query.exists();
  }

  /// The sum of `column` as `type`; zero when no rows match.
  public <V> V sum(Class<V> type, String column) {
    return query.sum(type, column(column));
  }

  /// The average of `column`; null when no rows match.
  public <V> @Nullable V avg(Class<V> type, String column) {
    return query.avg(type, column(column));
  }

  /// The smallest value of `column`; null when no rows match.
  public <V> @Nullable V min(Class<V> type, String column) {
    return query.min(type, column(column));
  }

  /// The largest value of `column`; null when no rows match.
  public <V> @Nullable V max(Class<V> type, String column) {
    return query.max(type, column(column));
  }

  /// Hands the matching models to `action` in pages of `size`, by key, each page with its
  /// eager loads. The query's order, limit and offset are replaced.
  public void chunkById(int size, Consumer<List<T>> action) {
    String key = qualified(meta.keyColumn());
    query.chunkById(meta, size, key, page -> action.accept(loadAll(page)));
  }

  /// The matching models as a lazy stream read in pages of `size` by key. Eager loads are not
  /// supported here (they would run per model): use [#chunkById] for them.
  public Stream<T> lazyById(int size) {
    if (eager != null || counts != null) {
      throw new UnsupportedOperationException(
          "lazyById cannot eager-load relationships; use chunkById");
    }
    String key = qualified(meta.keyColumn());
    return query.lazyById(meta, size, key);
  }

  // ---- Pages -----------------------------------------------------------------------------

  /// One page of models with the total, with the eager loads applied to the page's models
  /// only: a count, then the page's rows (skipped when the page starts past the last row),
  /// then one query per relationship level. See [Query#paginate(RowMapper, Page)].
  ///
  /// ```java
  /// Paginator<Post> posts = Models.query(Post.class).latest().with("user")
  ///     .paginate(Page.fromRequest(15));
  /// ```
  public Paginator<T> paginate(Page page) {
    Paginator<T> paginator = query.paginate(meta, page);
    return eager == null && counts == null
        ? paginator
        : paginator.withItems(loadAll(paginator.items()));
  }

  /// One page of models without the total: one query reading a row more than the page holds,
  /// then the eager loads of the page's models.
  public SimplePaginator<T> simplePaginate(Page page) {
    SimplePaginator<T> paginator = query.simplePaginate(meta, page);
    return eager == null && counts == null
        ? paginator
        : paginator.withItems(loadAll(paginator.items()));
  }

  // ---- Write -----------------------------------------------------------------------------

  /// Updates every matching row, setting `updated_at` too when the model has it and it is not
  /// given; returns how many rows changed. Values may be `DB.raw(...)`.
  public long update(Values values) {
    for (int i = 0; i < values.size(); i++) {
      requireColumn(values.column(i));
    }
    Values encoded = meta.hasCustomWrite() ? Models.encodeValues(meta, values) : values;
    String updatedAt = meta.updatedAtColumn();
    Values set = encoded;
    if (updatedAt != null && !encoded.has(updatedAt)) {
      set = encoded.with(updatedAt, db.clock().instant().truncatedTo(ChronoUnit.MICROS));
    }
    return query.update(set);
  }

  /// Deletes every matching row; returns how many.
  public long delete() {
    return query.delete();
  }

  /// The select this query would run, with its bound values.
  public Sql toSql() {
    return query.toSql();
  }

  // ---- For the model layer ---------------------------------------------------------------

  /// The underlying query, for conditions the loader adds on other tables.
  Query query() {
    return query;
  }

  /// Whether a limit or page was set.
  boolean limited() {
    return limited;
  }

  /// Runs the select with `rowMapper` and applies the eager loads.
  List<T> fetch(RowMapper<T> rowMapper) {
    return loadAll(query.get(rowMapper));
  }

  private T loaded(T model) {
    if (eager == null && counts == null) {
      return model;
    }
    return loadAll(List.of(model)).getFirst();
  }

  private List<T> loadAll(List<T> models) {
    List<T> out = models;
    if (eager != null) {
      out = EagerLoader.load(db, meta, out, eager, false);
    }
    if (counts != null) {
      out = EagerLoader.count(db, meta, out, counts);
    }
    return out;
  }

  // ---- Columns ---------------------------------------------------------------------------

  /// A checked column of this model, as `table.column`.
  private String column(String column) {
    int dot = column.indexOf('.');
    if (dot < 0) {
      requireColumn(column);
      return qualified(column);
    }
    if (isOwnTable(column, dot) && meta.hasColumn(column.substring(dot + 1))) {
      return column;
    }
    throw unknown(column);
  }

  /// A checked column of this model, or a `table.column` of another table, unchecked.
  /// `table.column`, made once per model for its own columns.
  private String qualified(String column) {
    int i = meta.columns().indexOf(column);
    return i >= 0 ? shape.qualified()[i] : meta.table() + "." + column;
  }

  private String anyColumn(String column) {
    int dot = column.indexOf('.');
    return dot >= 0 && !isOwnTable(column, dot) ? column : column(column);
  }

  private boolean isOwnTable(String column, int dot) {
    String table = meta.table();
    return dot == table.length() && column.startsWith(table);
  }

  private void requireColumn(String column) {
    if (!meta.hasColumn(column)) {
      throw unknown(column);
    }
  }

  private IllegalArgumentException unknown(String column) {
    return new IllegalArgumentException(
        meta.type().getSimpleName() + " has no column '" + column + "'");
  }

  private String createdAt() {
    String column = meta.createdAtColumn();
    if (column == null) {
      throw new IllegalArgumentException(
          meta.type().getSimpleName() + " has no createdAt column: name the column to order by");
    }
    return column;
  }
}
