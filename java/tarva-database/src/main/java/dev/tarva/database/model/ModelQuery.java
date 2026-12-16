package dev.tarva.database.model;

import dev.tarva.database.DB;
import dev.tarva.database.Database;
import dev.tarva.database.Identifiers;
import dev.tarva.database.MultipleRowsException;
import dev.tarva.database.NotFoundException;
import dev.tarva.database.Row;
import dev.tarva.database.RowMapper;
import dev.tarva.database.Values;
import dev.tarva.database.pagination.CursorPage;
import dev.tarva.database.pagination.CursorPaginator;
import dev.tarva.database.pagination.Page;
import dev.tarva.database.pagination.Paginator;
import dev.tarva.database.pagination.SimplePaginator;
import dev.tarva.database.query.Query;
import dev.tarva.database.query.Sql;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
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
  private final String tableRef;
  private @Nullable List<EagerPath> eager;
  private @Nullable List<String> counts;
  private @Nullable List<RelationAggregate> aggregates;
  private boolean limited;
  private TrashedScope trashed = TrashedScope.WITHOUT;
  private boolean trashedApplied;
  private boolean scopesApplied;
  private boolean withoutAllGlobalScopes;
  private @Nullable Set<String> excludedGlobalScopes;

  /// A query on the model's table selecting its columns.
  ModelQuery(ModelMeta<T> meta, Database db) {
    this(meta, db, ModelQueryLog.table(db, meta.table()), meta.table());
    // The select list `select(shape.qualified())` would write, quoted once per model.
    query.selectRaw(shape.select(db.dialect()), NO_ARGS);
  }

  /// A query selecting the model's columns and one more (`post_tag.post_id as key`).
  ModelQuery(ModelMeta<T> meta, Database db, String extraColumn) {
    this(meta, db, ModelQueryLog.table(db, meta.table()), meta.table());
    String[] model = shape.qualified();
    String[] select = Arrays.copyOf(model, model.length + 1);
    select[model.length] = extraColumn;
    query.select(select);
  }

  /// A query over `query`, which the caller has set up (a where group or subquery).
  ModelQuery(ModelMeta<T> meta, Database db, Query query, String tableRef) {
    this.meta = meta;
    this.shape = ModelColumns.of(meta.type());
    this.db = db;
    this.query = query;
    this.tableRef = tableRef;
  }

  private ModelQuery(ModelMeta<T> meta, Database db, Query query) {
    this(meta, db, query, meta.table());
    this.trashedApplied = true;
    this.scopesApplied = true;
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

  /// `column in (<subquery>)`.
  public ModelQuery<T> whereIn(String column, Query subquery) {
    query.whereIn(column(column), subquery);
    return this;
  }

  /// `column not in (<subquery>)`.
  public ModelQuery<T> whereNotIn(String column, Query subquery) {
    query.whereNotIn(column(column), subquery);
    return this;
  }

  /// Filters rows where the JSON column contains `value`.
  public ModelQuery<T> whereJsonContains(String column, Object value) {
    query.whereJsonContains(column(column), value);
    return this;
  }

  /// Filters rows by the length of a JSON array column.
  public ModelQuery<T> whereJsonLength(String column, String operator, int length) {
    query.whereJsonLength(column(column), operator, length);
    return this;
  }

  /// Full-text search across model `columns`.
  public ModelQuery<T> whereFullText(List<String> columns, String search) {
    List<String> qualifiedCols = new ArrayList<>(columns.size());
    for (String c : columns) {
      qualifiedCols.add(column(c));
    }
    query.whereFullText(qualifiedCols, search);
    return this;
  }

  /// Full-text search on a single model `column`.
  public ModelQuery<T> whereFullText(String column, String search) {
    query.whereFullText(List.of(column(column)), search);
    return this;
  }

  /// `exists (<subquery>)`.
  public ModelQuery<T> whereExists(Query subquery) {
    query.whereExists(subquery);
    return this;
  }

  /// `or exists (<subquery>)`.
  public ModelQuery<T> orWhereExists(Query subquery) {
    query.orWhereExists(subquery);
    return this;
  }

  /// `not exists (<subquery>)`.
  public ModelQuery<T> whereNotExists(Query subquery) {
    query.whereNotExists(subquery);
    return this;
  }

  /// `or not exists (<subquery>)`.
  public ModelQuery<T> orWhereNotExists(Query subquery) {
    query.orWhereNotExists(subquery);
    return this;
  }

  /// `column operator (<subquery>)`.
  public ModelQuery<T> whereSub(String column, String operator, Query subquery) {
    query.whereSub(column(column), operator, subquery);
    return this;
  }

  /// `or column operator (<subquery>)`.
  public ModelQuery<T> orWhereSub(String column, String operator, Query subquery) {
    query.orWhereSub(column(column), operator, subquery);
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

  /// Orders rows in the explicit order of `values` for `column`.
  public ModelQuery<T> inOrderOf(String column, Collection<?> values) {
    query.inOrderOf(column(column), values);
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

  /// `for update skip locked`, inside a transaction; ignored on SQLite.
  public ModelQuery<T> lockForUpdateSkipLocked() {
    query.lockForUpdateSkipLocked();
    return this;
  }

  /// `for update nowait`, inside a transaction; ignored on SQLite.
  public ModelQuery<T> lockForUpdateNoWait() {
    query.lockForUpdateNoWait();
    return this;
  }

  /// `for share`; ignored on SQLite.
  public ModelQuery<T> sharedLock() {
    query.sharedLock();
    return this;
  }

  /// `for share skip locked`; ignored on SQLite.
  public ModelQuery<T> sharedLockSkipLocked() {
    query.sharedLockSkipLocked();
    return this;
  }

  /// `for share nowait`; ignored on SQLite.
  public ModelQuery<T> sharedLockNoWait() {
    query.sharedLockNoWait();
    return this;
  }

  // ---- Relationship existence filters ----------------------------------------------------

  /// Filters to models that have at least one related row in `relation`.
  public ModelQuery<T> has(String relation) {
    return has(relation, ">=", 1);
  }

  /// Filters to models whose related row count in `relation` satisfies `operator count`.
  public ModelQuery<T> has(String relation, String operator, long count) {
    RelationFilters.has(this, db, relation, null, operator, count);
    return this;
  }

  /// Filters to models that have no related rows in `relation`.
  public ModelQuery<T> doesntHave(String relation) {
    return has(relation, "=", 0);
  }

  /// Filters to models having at least one related row in `relation` matching `constraint`.
  public ModelQuery<T> whereHas(String relation, UnaryOperator<ModelQuery<?>> constraint) {
    return whereHas(relation, constraint, ">=", 1);
  }

  /// Filters to models whose constrained related row count satisfies `operator count`.
  public ModelQuery<T> whereHas(
      String relation, UnaryOperator<ModelQuery<?>> constraint, String operator, long count) {
    RelationFilters.has(this, db, relation, constraint, operator, count);
    return this;
  }

  /// Filters to models having no related rows in `relation` matching `constraint`.
  public ModelQuery<T> whereDoesntHave(String relation, UnaryOperator<ModelQuery<?>> constraint) {
    return whereHas(relation, constraint, "=", 0);
  }

  /// Shorthand for `whereHas(relation, q -> q.whereEq(column, value))`.
  public ModelQuery<T> whereRelation(String relation, String column, @Nullable Object value) {
    return whereHas(relation, q -> q.whereEq(column, value));
  }

  /// Shorthand for `whereHas(relation, q -> q.where(column, operator, value))`.
  public ModelQuery<T> whereRelation(
      String relation, String column, String operator, @Nullable Object value) {
    return whereHas(relation, q -> q.where(column, operator, value));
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

  /// Fills the `@Sum(relation, column)` component with the sum of `column` across `relation`.
  public ModelQuery<T> withSum(String relation, String column) {
    return addAggregate(relation, column, AggregateKind.SUM);
  }

  /// Fills the `@Avg(relation, column)` component with the average of `column` across `relation`.
  public ModelQuery<T> withAvg(String relation, String column) {
    return addAggregate(relation, column, AggregateKind.AVG);
  }

  /// Fills the `@Min(relation, column)` component with the minimum of `column` across `relation`.
  public ModelQuery<T> withMin(String relation, String column) {
    return addAggregate(relation, column, AggregateKind.MIN);
  }

  /// Fills the `@Max(relation, column)` component with the maximum of `column` across `relation`.
  public ModelQuery<T> withMax(String relation, String column) {
    return addAggregate(relation, column, AggregateKind.MAX);
  }

  /// Fills the `@Exists(relation)` component with whether any related row exists.
  public ModelQuery<T> withExists(String relation) {
    return addAggregate(relation, "", AggregateKind.EXISTS);
  }

  private ModelQuery<T> addAggregate(String relation, String column, AggregateKind kind) {
    RelationAggregate agg = EagerLoader.checkAggregate(meta, relation, column, kind);
    List<RelationAggregate> list = aggregates;
    if (list == null) {
      list = new ArrayList<>(2);
      aggregates = list;
    }
    if (!list.contains(agg)) {
      list.add(agg);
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

  /// Includes soft-deleted rows in the query results (no-op on models without `@SoftDeletes`).
  public ModelQuery<T> withTrashed() {
    this.trashed = TrashedScope.WITH;
    return this;
  }

  /// Filters the query to only soft-deleted rows. Throws [IllegalArgumentException] if the model
  /// is not annotated with `@SoftDeletes`.
  public ModelQuery<T> onlyTrashed() {
    requireSoftDeletes("onlyTrashed");
    this.trashed = TrashedScope.ONLY;
    return this;
  }

  private String requireSoftDeletes(String operation) {
    String col = meta.softDeleteColumn();
    if (col == null) {
      throw new IllegalArgumentException(
          meta.type().getSimpleName() + " does not use @SoftDeletes (" + operation + ")");
    }
    return col;
  }

  /// Excludes the named global scope registered via [Models#addGlobalScope] from this query.
  /// Does not affect `@SoftDeletes` (use [#withTrashed()] or [#onlyTrashed()] for soft deletes).
  public ModelQuery<T> withoutGlobalScope(String name) {
    Set<String> set = excludedGlobalScopes;
    if (set == null) {
      set = new LinkedHashSet<>(4);
      excludedGlobalScopes = set;
    }
    set.add(name);
    return this;
  }

  /// Excludes all custom global scopes registered via [Models#addGlobalScope] from this query.
  /// Does not affect `@SoftDeletes` (use [#withTrashed()] or [#onlyTrashed()] for soft deletes).
  public ModelQuery<T> withoutGlobalScopes() {
    this.withoutAllGlobalScopes = true;
    return this;
  }

  /// Excludes the listed named global scopes from this query.
  public ModelQuery<T> withoutGlobalScopes(String... names) {
    for (String name : names) {
      withoutGlobalScope(name);
    }
    return this;
  }

  void applyTrashedScopePublic() {
    applyScopes();
  }

  private void applyScopes() {
    applyTrashedScope();
    applyGlobalScopes();
  }

  private void applyGlobalScopes() {
    if (scopesApplied || withoutAllGlobalScopes) {
      return;
    }
    scopesApplied = true;
    Map<String, UnaryOperator<ModelQuery<T>>> scopes = db.globalScopes().forType(meta.type());
    if (scopes == null || scopes.isEmpty()) {
      return;
    }
    for (Map.Entry<String, UnaryOperator<ModelQuery<T>>> entry : scopes.entrySet()) {
      if (excludedGlobalScopes != null && excludedGlobalScopes.contains(entry.getKey())) {
        continue;
      }
      entry.getValue().apply(this);
    }
  }

  private void applyTrashedScope() {
    if (trashedApplied) {
      return;
    }
    trashedApplied = true;
    String col = meta.softDeleteColumn();
    if (col == null) {
      return;
    }
    if (trashed == TrashedScope.WITHOUT) {
      query.whereNull(qualified(col));
    } else if (trashed == TrashedScope.ONLY) {
      query.whereNotNull(qualified(col));
    }
  }

  // ---- Read ------------------------------------------------------------------------------

  /// Every matching model, with its eager loads; an empty list when none match.
  public List<T> get() {
    return fetch(meta);
  }

  /// The first model; [NotFoundException] (a 404 in a handler) when there is none.
  public T first() {
    applyScopes();
    return loaded(query.first(meta));
  }

  /// The first matching model, or `null` when there is none.
  public @Nullable T firstOrNull() {
    applyScopes();
    T found = query.firstOrNull(meta);
    return found == null ? null : loaded(found);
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
    applyScopes();
    return loaded(query.sole(meta));
  }

  /// One column of every matching row.
  public <V> List<V> pluck(Class<V> type, String column) {
    applyScopes();
    return query.pluck(type, column(column));
  }

  /// One typed column of every matching row (e.g. `pluck(Post_.title)`).
  public <V> List<V> pluck(TypedColumn<T, V> column) {
    applyScopes();
    return query.pluck(column.type(), column(column.name()));
  }

  /// One column of the first matching row; [NotFoundException] when there is none.
  public <V> V value(Class<V> type, String column) {
    applyScopes();
    return query.value(type, column(column));
  }

  /// One typed column of the first matching row; [NotFoundException] when there is none.
  public <V> V value(TypedColumn<T, V> column) {
    applyScopes();
    return query.value(column.type(), column(column.name()));
  }

  /// The number of matching rows.
  public long count() {
    applyScopes();
    return query.count();
  }

  /// Whether any row matches.
  public boolean exists() {
    applyScopes();
    return query.exists();
  }

  /// The sum of `column` as `type`; zero when no rows match.
  public <V> V sum(Class<V> type, String column) {
    applyScopes();
    return query.sum(type, column(column));
  }

  /// The average of `column`; null when no rows match.
  public <V> @Nullable V avg(Class<V> type, String column) {
    applyScopes();
    return query.avg(type, column(column));
  }

  /// The smallest value of `column`; null when no rows match.
  public <V> @Nullable V min(Class<V> type, String column) {
    applyScopes();
    return query.min(type, column(column));
  }

  /// The largest value of `column`; null when no rows match.
  public <V> @Nullable V max(Class<V> type, String column) {
    applyScopes();
    return query.max(type, column(column));
  }

  /// Hands the matching models to `action` in pages of `size`, by key, each page with its
  /// eager loads. The query's order, limit and offset are replaced.
  public void chunkById(int size, Consumer<List<T>> action) {
    applyScopes();
    String key = qualified(meta.keyColumn());
    query.chunkById(meta, size, key, page -> action.accept(loadAll(page)));
  }

  /// The matching models as a lazy stream read in pages of `size` by key. Eager loads are not
  /// supported here (they would run per model): use [#chunkById] for them.
  public Stream<T> lazyById(int size) {
    if (eager != null || counts != null || aggregates != null) {
      throw new UnsupportedOperationException(
          "lazyById cannot eager-load relationships; use chunkById");
    }
    applyScopes();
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
    applyScopes();
    Paginator<T> paginator = query.paginate(meta, page);
    return eager == null && counts == null && aggregates == null
        ? paginator
        : paginator.withItems(loadAll(paginator.items()));
  }

  /// One page of models without the total: one query reading a row more than the page holds,
  /// then the eager loads of the page's models.
  public SimplePaginator<T> simplePaginate(Page page) {
    applyScopes();
    SimplePaginator<T> paginator = query.simplePaginate(meta, page);
    return eager == null && counts == null && aggregates == null
        ? paginator
        : paginator.withItems(loadAll(paginator.items()));
  }

  /// Keyset-paginated slice of models without `OFFSET` or `COUNT(*)`. Defaults to ordering by
  /// the model's key column ascending if no `orderBy` was set, and applies eager loads/counts/aggregates
  /// to the returned page only.
  public CursorPaginator<T> cursorPaginate(CursorPage page) {
    applyScopes();
    if (query.orderSpecs().isEmpty() && !query.hasUnstructuredOrder()) {
      orderBy(meta.keyColumn());
    }
    CursorPaginator<T> paginator = query.cursorPaginate(meta, page);
    return eager == null && counts == null && aggregates == null
        ? paginator
        : paginator.withItems(loadAll(paginator.items()));
  }

  /// Type-safe inner join ensuring `localKey` belongs to `T`, `foreignKey` belongs to `J`, and
  /// both columns share the exact same key type `K`.
  public <J, K> ModelQuery<T> join(
      Class<J> target, TypedColumn<T, K> localKey, TypedColumn<J, K> foreignKey) {
    ModelMeta<J> targetMeta = ModelMeta.of(target);
    query.join(
        targetMeta.table(),
        tableRef + "." + localKey.name(),
        "=",
        targetMeta.table() + "." + foreignKey.name());
    return this;
  }

  /// Type-safe left join ensuring `localKey` belongs to `T`, `foreignKey` belongs to `J`, and
  /// both columns share the exact same key type `K`.
  public <J, K> ModelQuery<T> leftJoin(
      Class<J> target, TypedColumn<T, K> localKey, TypedColumn<J, K> foreignKey) {
    ModelMeta<J> targetMeta = ModelMeta.of(target);
    query.leftJoin(
        targetMeta.table(),
        tableRef + "." + localKey.name(),
        "=",
        targetMeta.table() + "." + foreignKey.name());
    return this;
  }

  /// Type-safe two-column projection directly into a DTO constructor (`PostSummary::new`).
  public <A, B, R> List<R> selectInto(
      BiFunction<A, B, R> constructor, TypedColumn<T, A> a, TypedColumn<T, B> b) {
    applyScopes();
    Class<A> typeA = a.type();
    Class<B> typeB = b.type();
    return query.select(column(a.name()), column(b.name()))
        .get(row -> constructor.apply(readNonNull(row, 0, typeA), readNonNull(row, 1, typeB)));
  }

  /// Type-safe three-column projection directly into a DTO constructor.
  public <A, B, C, R> List<R> selectInto(
      TriFunction<A, B, C, R> constructor,
      TypedColumn<T, A> a,
      TypedColumn<T, B> b,
      TypedColumn<T, C> c) {
    applyScopes();
    Class<A> typeA = a.type();
    Class<B> typeB = b.type();
    Class<C> typeC = c.type();
    return query.select(column(a.name()), column(b.name()), column(c.name()))
        .get(row -> constructor.apply(
            readNonNull(row, 0, typeA),
            readNonNull(row, 1, typeB),
            readNonNull(row, 2, typeC)));
  }

  private static <V> V readNonNull(Row row, int index, Class<V> type) {
    V value = row.get(index, type);
    if (value == null) {
      throw new IllegalStateException("unexpected NULL value at column index " + index);
    }
    return value;
  }

  // ---- Write -----------------------------------------------------------------------------

  /// Type-safe bulk update using [TypedColumn#set(Object)] and [TypedColumn#incrementBy(Number)].
  @SafeVarargs
  public final long update(ColumnAssignment<T>... assignments) {
    if (assignments.length == 0) {
      return 0;
    }
    @Nullable Object[] pairs = new Object[assignments.length * 2];
    for (int i = 0; i < assignments.length; i++) {
      ColumnAssignment<T> a = assignments[i];
      pairs[i * 2] = a.column();
      if (a.increment()) {
        String quoted = Identifiers.quote(db.dialect(), a.column());
        pairs[i * 2 + 1] = DB.raw(quoted + " + ?", a.value());
      } else {
        pairs[i * 2 + 1] = a.value();
      }
    }
    return update(Values.of(pairs));
  }

  /// Updates every matching row, setting `updated_at` too when the model has it and it is not
  /// given; returns how many rows changed. Values may be `DB.raw(...)`.
  public long update(Values values) {
    applyScopes();
    for (int i = 0; i < values.size(); i++) {
      requireColumn(values.column(i));
    }
    Values encoded = meta.hasCustomWrite() ? Models.encodeValues(meta, values) : values;
    String updatedAt = meta.updatedAtColumn();
    Values set = encoded;
    if (updatedAt != null && !encoded.has(updatedAt)) {
      set = encoded.with(updatedAt, db.now());
    }
    return query.update(set);
  }

  /// Deletes every matching row; for `@SoftDeletes` models, stamps the soft-delete column
  /// instead of issuing SQL `DELETE`. Returns how many rows changed.
  public long delete() {
    applyScopes();
    String softDelete = meta.softDeleteColumn();
    if (softDelete != null) {
      java.time.Instant now = db.now();
      Values set = Values.of(softDelete, now);
      String updatedAt = meta.updatedAtColumn();
      if (updatedAt != null) {
        set = set.with(updatedAt, now);
      }
      return query.update(set);
    }
    return query.delete();
  }

  /// Permanently removes matching rows with SQL `DELETE`, even for `@SoftDeletes` models.
  /// Call [#withTrashed()] or [#onlyTrashed()] first to include soft-deleted rows.
  public long forceDelete() {
    applyScopes();
    return query.delete();
  }

  /// Restores soft-deleted rows matching this query by clearing the soft-delete column.
  /// Returns how many rows were restored.
  public long restore() {
    String softDelete = requireSoftDeletes("restore");
    if (trashed == TrashedScope.WITHOUT) {
      trashed = TrashedScope.ONLY;
    }
    applyScopes();
    Values set = Values.of(softDelete, null);
    String updatedAt = meta.updatedAtColumn();
    if (updatedAt != null) {
      set = set.with(updatedAt, db.now());
    }
    return query.update(set);
  }

  /// The select this query would run, with its bound values.
  public Sql toSql() {
    applyScopes();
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
    applyScopes();
    return loadAll(query.get(rowMapper));
  }

  private T loaded(T model) {
    if (eager == null && counts == null && aggregates == null) {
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
    if (aggregates != null) {
      out = EagerLoader.aggregate(db, meta, out, aggregates);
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
    if (!tableRef.equals(meta.table())) {
      return tableRef + "." + column;
    }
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
