package dev.tarva.database.query;

import dev.tarva.database.Database;
import dev.tarva.database.DatabaseFailure;
import dev.tarva.database.Dialect;
import dev.tarva.database.ExecResult;
import dev.tarva.database.Identifiers;
import dev.tarva.database.MultipleRowsException;
import dev.tarva.database.NotFoundException;
import dev.tarva.database.QueryException;
import dev.tarva.database.Raw;
import dev.tarva.database.Row;
import dev.tarva.database.RowMapper;
import dev.tarva.database.Values;
import dev.tarva.database.pagination.Cursor;
import dev.tarva.database.pagination.CursorPage;
import dev.tarva.database.pagination.CursorPaginator;
import dev.tarva.database.pagination.Page;
import dev.tarva.database.pagination.Paginator;
import dev.tarva.database.pagination.SimplePaginator;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;
import org.jspecify.annotations.Nullable;

/// A query on one table, built step by step and run by a terminal method such as [#get(Class)],
/// [#count()] or [#update(Values)]:
///
/// ```java
/// List<Post> posts = DB.table("posts")
///     .whereEq("user_id", userId)
///     .whereGroup(q -> q.whereGt("votes", 10).orWhereEq("pinned", true))
///     .latest("created_at")
///     .limit(20)
///     .get(Post.class);
/// ```
///
/// Every value is bound with `?`, never written into the SQL. Table and column names must be
/// `[A-Za-z_][A-Za-z0-9_]*`, optionally `table.column`; anything else is an
/// [IllegalArgumentException], so a name from user input cannot carry SQL. Raw SQL goes in only
/// through the `…Raw` methods and `DB.raw(...)` values; never build it from user input.
///
/// A query is a mutable builder for one thread. Terminal methods may be called more than once;
/// `find` and `updateOrInsert` add their conditions to the query, as in Laravel.
public final class Query {

  private final @Nullable Database db;
  private final Grammar grammar;
  /// The table name, without an alias.
  private final String table;
  /// The name columns are qualified with: the alias, or the table.
  private final String reference;
  /// The table as given, with its alias; checked when the query is made, quoted when it is
  /// compiled.
  private final String tableName;
  /// Derived-table subquery when built via [#fromSub], else null.
  private final @Nullable SqlBuilder fromSub;

  /// The parts, each made when first written to: most queries use one or two.
  private @Nullable SqlBuilder columns;
  private @Nullable SqlBuilder joins;
  private @Nullable SqlBuilder wheres;
  private @Nullable SqlBuilder groups;
  private @Nullable SqlBuilder havings;
  private @Nullable SqlBuilder orders;
  private @Nullable List<OrderSpec> orderSpecs;
  private boolean hasUnstructuredOrder;
  private @Nullable List<UnionClause> unions;
  private boolean distinct;
  private int limit = -1;
  /// A `long`, so a page far past the end (from a request) cannot overflow.
  private long offset = -1;
  private String lock = "";
  private @Nullable Consumer<String> listener;

  /// A query on `table` (`posts`, or `posts as p`) for `db`, which may be null for a query that
  /// is only compiled.
  Query(@Nullable Database db, Grammar grammar, String table) {
    grammar.checkTable(table);
    this.db = db;
    this.grammar = grammar;
    this.tableName = table;
    this.table = Grammar.baseTable(table);
    this.reference = Grammar.tableReference(table);
    this.fromSub = null;
  }

  private Query(@Nullable Database db, Grammar grammar, SqlBuilder fromSub, String alias) {
    Identifiers.check(alias);
    if (alias.indexOf('.') >= 0) {
      throw new IllegalArgumentException("fromSub alias must not contain '.': " + alias);
    }
    this.db = db;
    this.grammar = grammar;
    this.tableName = alias;
    this.table = alias;
    this.reference = alias;
    this.fromSub = fromSub;
  }

  /// Calls `listener` with the SQL of each statement this query runs, just before it runs,
  /// never with the bound values: for debugging aids such as the model layer's query log.
  /// Replaces any listener set before.
  public Query onStatement(Consumer<String> listener) {
    this.listener = listener;
    return this;
  }

  /// A nested query for a where group, sharing the parent's table.
  private Query(Query parent) {
    this.db = parent.db;
    this.grammar = parent.grammar;
    this.table = parent.table;
    this.reference = parent.reference;
    this.tableName = parent.tableName;
    this.fromSub = null;
  }

  /// A query on `table` (`posts`, or `posts as p`); `DB.table(table)` calls this with the bound
  /// database.
  public static Query table(Database db, String table) {
    return new Query(db, Grammar.of(db.dialect()), table);
  }

  /// A compile-only query on `table` for a given `dialect` (for inspecting SQL with [#toSql()]).
  public static Query forDialect(Dialect dialect, String table) {
    return new Query(null, Grammar.of(dialect), table);
  }

  /// A query selecting from a derived table subquery (`from (<subquery>) as <alias>`).
  public static Query fromSub(Database db, Query subquery, String alias) {
    Grammar g = Grammar.of(db.dialect());
    return new Query(db, g, g.select(subquery), alias);
  }

  /// Compile-only derived table subquery for a given dialect.
  static Query fromSub(Dialect dialect, Query subquery, String alias) {
    Grammar g = Grammar.of(dialect);
    return new Query(null, g, g.select(subquery), alias);
  }

  // ---- Columns ---------------------------------------------------------------------------

  /// The columns to read, replacing any chosen before: `*`, `table.*`, `column`,
  /// `table.column`, or either of the last two with ` as alias`. None means `*`.
  public Query select(String... columns) {
    SqlBuilder chosen = new SqlBuilder();
    for (int i = 0; i < columns.length; i++) {
      grammar.select(i == 0 ? chosen : chosen.append(", "), columns[i]);
    }
    this.columns = chosen;
    return this;
  }

  /// Adds a raw select expression, such as `count(*) as total`.
  public Query selectRaw(String sql, @Nullable Object... args) {
    SqlBuilder.checkRaw(sql, args);
    SqlBuilder chosen = part(columns);
    columns = chosen;
    if (!chosen.isEmpty()) {
      chosen.append(", ");
    }
    chosen.raw(sql, args);
    return this;
  }

  /// Adds a scalar subquery to the select list: `(<subquery>) as "alias"`.
  public Query selectSub(String alias, Query subquery) {
    Identifiers.check(alias);
    if (alias.indexOf('.') >= 0) {
      throw new IllegalArgumentException("selectSub alias must not contain '.': " + alias);
    }
    SqlBuilder sub = grammar.select(subquery);
    SqlBuilder chosen = part(columns);
    columns = chosen;
    if (!chosen.isEmpty()) {
      chosen.append(", ");
    }
    chosen.append('(').append(sub).append(") as ").append(grammar.wrap(alias));
    return this;
  }

  /// Returns each distinct row once.
  public Query distinct() {
    distinct = true;
    return this;
  }

  // ---- Where -----------------------------------------------------------------------------

  /// `column operator ?`. The operator is one of `=`, `!=`, `<>`, `<`, `<=`, `>`, `>=`,
  /// `like`, `not like`. A null value with `=` becomes `is null`, and with `!=` or `<>`
  /// becomes `is not null`. The value may be `DB.raw(...)`.
  public Query where(String column, String operator, @Nullable Object value) {
    return basic(false, column, operator, value);
  }

  /// [#where(String, String, Object)] joined with `or`.
  public Query orWhere(String column, String operator, @Nullable Object value) {
    return basic(true, column, operator, value);
  }

  public Query whereEq(String column, @Nullable Object value) {
    return basic(false, column, "=", value);
  }

  public Query whereNe(String column, @Nullable Object value) {
    return basic(false, column, "!=", value);
  }

  public Query whereLt(String column, @Nullable Object value) {
    return basic(false, column, "<", value);
  }

  public Query whereLe(String column, @Nullable Object value) {
    return basic(false, column, "<=", value);
  }

  public Query whereGt(String column, @Nullable Object value) {
    return basic(false, column, ">", value);
  }

  public Query whereGe(String column, @Nullable Object value) {
    return basic(false, column, ">=", value);
  }

  public Query orWhereEq(String column, @Nullable Object value) {
    return basic(true, column, "=", value);
  }

  public Query orWhereNe(String column, @Nullable Object value) {
    return basic(true, column, "!=", value);
  }

  public Query orWhereLt(String column, @Nullable Object value) {
    return basic(true, column, "<", value);
  }

  public Query orWhereLe(String column, @Nullable Object value) {
    return basic(true, column, "<=", value);
  }

  public Query orWhereGt(String column, @Nullable Object value) {
    return basic(true, column, ">", value);
  }

  public Query orWhereGe(String column, @Nullable Object value) {
    return basic(true, column, ">=", value);
  }

  private Query basic(boolean or, String column, String operator, @Nullable Object value) {
    String op = Grammar.operator(operator);
    Identifiers.check(column);
    SqlBuilder.checkValue(value);
    SqlBuilder w = grammar.name(where(or), column);
    if (value == null && (op.equals("=") || op.equals("!=") || op.equals("<>"))) {
      w.append(op.equals("=") ? " is null" : " is not null");
    } else {
      w.append(' ').append(op).append(' ').value(value);
    }
    return this;
  }

  /// `column like pattern`, ignoring case. See [#whereLike(String, String, boolean)].
  public Query whereLike(String column, String pattern) {
    return whereLike(column, pattern, false);
  }

  /// `column like pattern`, with `%` and `_` as wildcards, matching case or not as asked on
  /// every database: `ilike` on PostgreSQL, `like binary` on MySQL and MariaDB, and on SQLite
  /// (whose `like` ignores the case of ASCII letters only) `glob` with the pattern rewritten
  /// to glob syntax.
  public Query whereLike(String column, String pattern, boolean caseSensitive) {
    String quoted = grammar.wrap(column);
    grammar.like(where(false), quoted, pattern, caseSensitive, false);
    return this;
  }

  /// `column not like pattern`, ignoring case.
  public Query whereNotLike(String column, String pattern) {
    return whereNotLike(column, pattern, false);
  }

  /// The opposite of [#whereLike(String, String, boolean)].
  public Query whereNotLike(String column, String pattern, boolean caseSensitive) {
    String quoted = grammar.wrap(column);
    grammar.like(where(false), quoted, pattern, caseSensitive, true);
    return this;
  }

  public Query whereNull(String column) {
    Identifiers.check(column);
    grammar.name(where(false), column).append(" is null");
    return this;
  }

  public Query whereNotNull(String column) {
    Identifiers.check(column);
    grammar.name(where(false), column).append(" is not null");
    return this;
  }

  /// `column in (?, ?, …)`, one bound value per item. An empty collection matches no rows.
  public Query whereIn(String column, Collection<?> values) {
    return in(column, values, false);
  }

  /// `column not in (?, ?, …)`. An empty collection matches every row.
  public Query whereNotIn(String column, Collection<?> values) {
    return in(column, values, true);
  }

  private Query in(String column, Collection<?> values, boolean not) {
    Identifiers.check(column);
    for (Object v : values) {
      SqlBuilder.checkValue(v);
    }
    SqlBuilder w = where(false);
    if (values.isEmpty()) {
      w.append(not ? "1 = 1" : "0 = 1");
      return this;
    }
    long[] numbers = grammar.dialect() == Dialect.POSTGRES ? wholeNumbers(values) : null;
    if (numbers != null) {
      // One array parameter instead of one placeholder per item, so the statement's text, and
      // with it the prepared statement, is the same for every number of items. Only for whole
      // numbers: an array of text would compare as text against an enum or citext column.
      grammar.name(w, column).append(not ? " <> all(" : " = any(").value(numbers).append("::bigint[])");
      return this;
    }
    grammar.name(w, column).append(not ? " not in (" : " in (");
    boolean first = true;
    for (Object v : values) {
      if (!first) {
        w.append(", ");
      }
      w.value(v);
      first = false;
    }
    w.append(')');
    return this;
  }

  /// The values as a `long[]` when every one is a whole number, else null.
  private static long @Nullable [] wholeNumbers(Collection<?> values) {
    long[] numbers = new long[values.size()];
    int i = 0;
    for (Object v : values) {
      switch (v) {
        case Long n -> numbers[i++] = n;
        case Integer n -> numbers[i++] = n;
        case Short n -> numbers[i++] = n;
        case Byte n -> numbers[i++] = n;
        case null, default -> {
          return null;
        }
      }
    }
    return numbers;
  }

  /// `column between ? and ?`, both ends included.
  public Query whereBetween(String column, @Nullable Object low, @Nullable Object high) {
    Identifiers.check(column);
    SqlBuilder.checkValue(low);
    SqlBuilder.checkValue(high);
    grammar.name(where(false), column).append(" between ").value(low).append(" and ").value(high);
    return this;
  }

  /// Compares two columns: `whereColumn("updated_at", ">", "created_at")`.
  public Query whereColumn(String first, String operator, String second) {
    String op = Grammar.operator(operator);
    String a = grammar.wrap(first);
    String b = grammar.wrap(second);
    where(false).append(a).append(' ').append(op).append(' ').append(b);
    return this;
  }

  /// Conditions in parentheses, joined with `and`:
  /// `whereGroup(q -> q.whereEq("a", 1).orWhereEq("b", 2))` → `and (a = ? or b = ?)`. Only the
  /// group's where conditions are used.
  public Query whereGroup(Consumer<Query> group) {
    return group(false, group);
  }

  /// [#whereGroup(Consumer)] joined with `or`.
  public Query orWhereGroup(Consumer<Query> group) {
    return group(true, group);
  }

  private Query group(boolean or, Consumer<Query> group) {
    Query nested = new Query(this);
    group.accept(nested);
    SqlBuilder inner = nested.wheres;
    if (inner != null && !inner.isEmpty()) {
      where(or).append('(').append(inner).append(')');
    }
    return this;
  }

  /// A raw condition, joined with `and`, with its own `?` values. Never build the SQL from
  /// user input.
  public Query whereRaw(String sql, @Nullable Object... args) {
    SqlBuilder.checkRaw(sql, args);
    where(false).raw(sql, args);
    return this;
  }

  /// [#whereRaw(String, Object...)] joined with `or`.
  public Query orWhereRaw(String sql, @Nullable Object... args) {
    SqlBuilder.checkRaw(sql, args);
    where(true).raw(sql, args);
    return this;
  }

  /// `column in (<subquery>)`.
  public Query whereIn(String column, Query subquery) {
    return whereInSub(false, false, column, subquery);
  }

  /// `column not in (<subquery>)`.
  public Query whereNotIn(String column, Query subquery) {
    return whereInSub(false, true, column, subquery);
  }

  /// `or column in (<subquery>)`.
  public Query orWhereIn(String column, Query subquery) {
    return whereInSub(true, false, column, subquery);
  }

  /// `or column not in (<subquery>)`.
  public Query orWhereNotIn(String column, Query subquery) {
    return whereInSub(true, true, column, subquery);
  }

  private Query whereInSub(boolean or, boolean negate, String column, Query subquery) {
    Identifiers.check(column);
    SqlBuilder sub = grammar.select(subquery);
    grammar.name(where(or), column)
        .append(negate ? " not in (" : " in (")
        .append(sub)
        .append(')');
    return this;
  }

  /// `exists (<subquery>)`.
  public Query whereExists(Query subquery) {
    return existsSub(false, false, subquery);
  }

  /// `not exists (<subquery>)`.
  public Query whereNotExists(Query subquery) {
    return existsSub(false, true, subquery);
  }

  /// `or exists (<subquery>)`.
  public Query orWhereExists(Query subquery) {
    return existsSub(true, false, subquery);
  }

  /// `or not exists (<subquery>)`.
  public Query orWhereNotExists(Query subquery) {
    return existsSub(true, true, subquery);
  }

  private Query existsSub(boolean or, boolean negate, Query subquery) {
    SqlBuilder sub = grammar.select(subquery);
    where(or).append(negate ? "not exists (" : "exists (").append(sub).append(')');
    return this;
  }

  /// `column operator (<subquery>)`.
  public Query whereSub(String column, String operator, Query subquery) {
    return compareSub(false, column, operator, subquery);
  }

  /// `or column operator (<subquery>)`.
  public Query orWhereSub(String column, String operator, Query subquery) {
    return compareSub(true, column, operator, subquery);
  }

  private Query compareSub(boolean or, String column, String operator, Query subquery) {
    Identifiers.check(column);
    String op = Grammar.operator(operator);
    SqlBuilder sub = grammar.select(subquery);
    grammar.name(where(or), column).append(' ').append(op).append(" (").append(sub).append(')');
    return this;
  }

  /// Combines this query's rows with `other` using `UNION` (deduplicating rows).
  public Query union(Query other) {
    return addUnion(other, false);
  }

  /// Combines this query's rows with `other` using `UNION ALL`.
  public Query unionAll(Query other) {
    return addUnion(other, true);
  }

  private Query addUnion(Query other, boolean all) {
    if (unions == null) {
      unions = new ArrayList<>(2);
    }
    unions.add(new UnionClause(grammar.select(other), all));
    return this;
  }

  /// Applies `then` to this query only when `condition` is true:
  /// `when(search != null, q -> q.whereLike("title", "%" + search + "%"))`.
  public Query when(boolean condition, Consumer<Query> then) {
    if (condition) {
      then.accept(this);
    }
    return this;
  }

  /// The wheres, ready for one more condition joined with `and` or `or`. Callers check names
  /// and values first, so a refused argument leaves the query unchanged.
  private SqlBuilder where(boolean or) {
    SqlBuilder w = part(wheres);
    wheres = w;
    if (!w.isEmpty()) {
      w.append(or ? " or " : " and ");
    }
    return w;
  }

  /// `part`, or a new one when it has not been made yet.
  private static SqlBuilder part(@Nullable SqlBuilder part) {
    return part != null ? part : new SqlBuilder();
  }

  // ---- Order -----------------------------------------------------------------------------

  public Query orderBy(String column) {
    return order(column, " asc");
  }

  public Query orderByDesc(String column) {
    return order(column, " desc");
  }

  /// Newest first by `created_at`.
  public Query latest() {
    return order("created_at", " desc");
  }

  /// Newest first by `column`.
  public Query latest(String column) {
    return order(column, " desc");
  }

  /// Oldest first by `created_at`.
  public Query oldest() {
    return order("created_at", " asc");
  }

  /// Oldest first by `column`.
  public Query oldest(String column) {
    return order(column, " asc");
  }

  private Query order(String column, String direction) {
    Identifiers.check(column);
    grammar.name(nextOrder(), column).append(direction);
    if (orderSpecs == null) {
      orderSpecs = new ArrayList<>(2);
    }
    orderSpecs.add(new OrderSpec(column, direction.equals(" asc")));
    return this;
  }

  /// Orders rows in the explicit order of `values` for `column` using a `case` expression.
  public Query inOrderOf(String column, Collection<?> values) {
    Identifiers.check(column);
    if (values.isEmpty()) {
      return this;
    }
    hasUnstructuredOrder = true;
    SqlBuilder o = nextOrder();
    o.append("case ");
    grammar.name(o, column);
    int idx = 0;
    for (Object v : values) {
      o.append(" when ").value(v).append(" then ").append(Integer.toString(idx++));
    }
    o.append(" else ").append(Integer.toString(idx)).append(" end asc");
    return this;
  }

  /// A random order: `random()`, or `rand()` on MySQL and MariaDB.
  public Query inRandomOrder() {
    hasUnstructuredOrder = true;
    nextOrder().append(grammar.randomOrder());
    return this;
  }

  /// A raw order expression with its own `?` values.
  public Query orderByRaw(String sql, @Nullable Object... args) {
    SqlBuilder.checkRaw(sql, args);
    hasUnstructuredOrder = true;
    nextOrder().raw(sql, args);
    return this;
  }

  /// Removes every order added so far.
  public Query reorder() {
    if (orders != null) {
      orders.clear();
    }
    if (orderSpecs != null) {
      orderSpecs.clear();
    }
    hasUnstructuredOrder = false;
    return this;
  }

  private SqlBuilder nextOrder() {
    SqlBuilder o = part(orders);
    orders = o;
    if (!o.isEmpty()) {
      o.append(", ");
    }
    return o;
  }

  // ---- Group -----------------------------------------------------------------------------

  public Query groupBy(String... columns) {
    String[] quoted = new String[columns.length];
    for (int i = 0; i < columns.length; i++) {
      quoted[i] = grammar.wrap(columns[i]);
    }
    SqlBuilder g = part(groups);
    groups = g;
    for (String q : quoted) {
      if (!g.isEmpty()) {
        g.append(", ");
      }
      g.append(q);
    }
    return this;
  }

  /// `having column operator ?`, joined with `and`. The column may be a select alias.
  public Query having(String column, String operator, @Nullable Object value) {
    String op = Grammar.operator(operator);
    String quoted = grammar.wrap(column);
    SqlBuilder.checkValue(value);
    nextHaving().append(quoted).append(' ').append(op).append(' ').value(value);
    return this;
  }

  /// A raw having condition with its own `?` values: `havingRaw("count(*) > ?", 2)`.
  public Query havingRaw(String sql, @Nullable Object... args) {
    SqlBuilder.checkRaw(sql, args);
    nextHaving().raw(sql, args);
    return this;
  }

  private SqlBuilder nextHaving() {
    SqlBuilder h = part(havings);
    havings = h;
    if (!h.isEmpty()) {
      h.append(" and ");
    }
    return h;
  }

  // ---- Limit -----------------------------------------------------------------------------

  /// At most `n` rows.
  public Query limit(int n) {
    if (n < 0) {
      throw new IllegalArgumentException("limit must not be negative");
    }
    limit = n;
    return this;
  }

  /// Skips the first `n` rows.
  public Query offset(int n) {
    if (n < 0) {
      throw new IllegalArgumentException("offset must not be negative");
    }
    offset = n;
    return this;
  }

  /// Page `page` (counting from 1) of `perPage` rows.
  public Query forPage(int page, int perPage) {
    if (page < 1 || perPage < 1) {
      throw new IllegalArgumentException("page and perPage must be at least 1");
    }
    offset = (long) (page - 1) * perPage;
    limit = perPage;
    return this;
  }

  /// Returns a derived query keeping at most `limitPerGroup` rows per distinct `partitionColumn`
  /// value ordered by `orderColumn` using SQL `ROW_NUMBER() OVER (PARTITION BY ... ORDER BY ...)`.
  public Query limitPer(String partitionColumn, int limitPerGroup, String orderColumn, boolean desc) {
    if (limitPerGroup < 1) {
      throw new IllegalArgumentException("limitPerGroup must be >= 1");
    }
    String partCol = grammar.wrap(partitionColumn);
    String ordCol = grammar.wrap(orderColumn);
    String dir = desc ? "desc" : "asc";
    selectRaw(
        "row_number() over (partition by " + partCol + " order by " + ordCol + " " + dir + ") as __lj_rn");
    Query outer =
        db != null
            ? Query.fromSub(db, this, "__lj_ranked")
            : Query.fromSub(grammar.dialect(), this, "__lj_ranked");
    return outer.where("__lj_rn", "<=", limitPerGroup);
  }

  // ---- Joins -----------------------------------------------------------------------------

  /// `inner join table on first operator second`; `table` may be `table as alias`.
  public Query join(String table, String first, String operator, String second) {
    return join(" inner join ", table, first, operator, second);
  }

  public Query leftJoin(String table, String first, String operator, String second) {
    return join(" left join ", table, first, operator, second);
  }

  /// A right join; SQLite supports it from 3.39.
  public Query rightJoin(String table, String first, String operator, String second) {
    return join(" right join ", table, first, operator, second);
  }

  public Query crossJoin(String table) {
    String quoted = grammar.wrapTable(table);
    joins = part(joins).append(" cross join ").append(quoted);
    return this;
  }

  /// `inner join <table> on (<conditions>)` supporting multiple column and value predicates.
  public Query joinOn(String table, Consumer<JoinClause> clause) {
    return joinOn(" inner join ", table, clause);
  }

  /// `left join <table> on (<conditions>)` supporting multiple column and value predicates.
  public Query leftJoinOn(String table, Consumer<JoinClause> clause) {
    return joinOn(" left join ", table, clause);
  }

  private Query joinOn(String kind, String table, Consumer<JoinClause> build) {
    JoinClause jc = new JoinClause(grammar);
    build.accept(jc);
    if (jc.isEmpty()) {
      throw new IllegalArgumentException("joinOn requires at least one condition");
    }
    joins = part(joins).append(kind).append(grammar.wrapTable(table)).append(" on ").append(jc.sql());
    return this;
  }

  /// Filters rows where the JSON column contains `value` (PostgreSQL `@>`, MySQL `json_contains`,
  /// SQLite `exists (select 1 from json_each(...) where value = ?)`).
  public Query whereJsonContains(String column, Object value) {
    String col = grammar.wrap(column);
    Dialect d = grammar.dialect();
    if (d == Dialect.POSTGRES) {
      String json = dev.tarva.json.Json.string(value);
      return whereRaw(col + "::jsonb @> ?::jsonb", json);
    }
    if (d == Dialect.MYSQL || d == Dialect.MARIADB) {
      String json = dev.tarva.json.Json.string(value);
      return whereRaw("json_contains(" + col + ", ?)", json);
    }
    return whereRaw("exists (select 1 from json_each(" + col + ") where value = ?)", value);
  }

  /// Filters rows by the length of a JSON array column.
  public Query whereJsonLength(String column, String operator, int length) {
    String col = grammar.wrap(column);
    String op = Grammar.operator(operator);
    Dialect d = grammar.dialect();
    String fn =
        d == Dialect.POSTGRES
            ? "jsonb_array_length(" + col + "::jsonb)"
            : (d == Dialect.MYSQL || d == Dialect.MARIADB)
                ? "json_length(" + col + ")"
                : "json_array_length(" + col + ")";
    return whereRaw(fn + " " + op + " ?", length);
  }

  /// Full-text search across `columns`: PostgreSQL `to_tsvector`/`plainto_tsquery`, MySQL
  /// `match(...) against(? in natural language mode)`, and SQLite case-insensitive search fallback.
  public Query whereFullText(List<String> columns, String search) {
    if (columns.isEmpty()) {
      throw new IllegalArgumentException("whereFullText requires at least one column");
    }
    Dialect d = grammar.dialect();
    if (d == Dialect.POSTGRES) {
      StringBuilder concat = new StringBuilder();
      for (int i = 0; i < columns.size(); i++) {
        if (i > 0) {
          concat.append(" || ' ' || ");
        }
        concat.append("coalesce(").append(grammar.wrap(columns.get(i))).append(", '')");
      }
      return whereRaw(
          "to_tsvector('english', " + concat + ") @@ plainto_tsquery('english', ?)", search);
    }
    if (d == Dialect.MYSQL || d == Dialect.MARIADB) {
      StringBuilder cols = new StringBuilder();
      for (int i = 0; i < columns.size(); i++) {
        if (i > 0) {
          cols.append(", ");
        }
        cols.append(grammar.wrap(columns.get(i)));
      }
      return whereRaw("match(" + cols + ") against(? in natural language mode)", search);
    }
    StringBuilder expr = new StringBuilder("(");
    Object[] args = new Object[columns.size()];
    String pattern = "%" + search.toLowerCase(java.util.Locale.ROOT) + "%";
    for (int i = 0; i < columns.size(); i++) {
      if (i > 0) {
        expr.append(" or ");
      }
      expr.append("lower(").append(grammar.wrap(columns.get(i))).append(") like ?");
      args[i] = pattern;
    }
    expr.append(')');
    return whereRaw(expr.toString(), args);
  }

  /// Orders rows by vector similarity distance (pgvector `<=>`, `<->`, `<#>`).
  public Query orderByVectorDistance(String column, float[] embedding, VectorMetric metric) {
    String literal = formatVectorLiteral(embedding);
    String col = grammar.wrap(column);
    return orderByRaw(col + " " + metric.pgOperator() + " ?::vector asc", literal);
  }

  /// Selects the computed vector distance as `alias` alongside existing selected columns.
  public Query selectVectorDistance(
      String column, float[] embedding, VectorMetric metric, String alias) {
    String literal = formatVectorLiteral(embedding);
    String col = grammar.wrap(column);
    return selectRaw(
        col + " " + metric.pgOperator() + " ?::vector as " + grammar.wrap(alias), literal);
  }

  /// Inserts rows produced by `selectQuery` (`insert into <table> (<columns>) <select>`).
  public long insertUsing(List<String> columns, Query selectQuery) {
    if (columns.isEmpty()) {
      throw new IllegalArgumentException("insertUsing requires at least one column");
    }
    SqlBuilder sb = new SqlBuilder(128, 4);
    sb.append("insert into ").append(grammar.wrap(table)).append(" (");
    for (int i = 0; i < columns.size(); i++) {
      if (i > 0) {
        sb.append(", ");
      }
      sb.append(grammar.wrap(columns.get(i)));
    }
    sb.append(") ");
    Sql sub = selectQuery.toSql();
    sb.raw(sub.sql(), sub.args());
    return exec(sb).rowsAffected();
  }

  /// Inserts one row and returns the requested columns via SQL `RETURNING` (PostgreSQL & SQLite 3.35+).
  public List<Row> insertReturning(Values values, String... returningColumns) {
    SqlBuilder sb = grammar.insert(this, List.of(values), false);
    sb.append(" returning ");
    if (returningColumns.length == 0) {
      sb.append('*');
    } else {
      for (int i = 0; i < returningColumns.length; i++) {
        if (i > 0) {
          sb.append(", ");
        }
        sb.append(grammar.wrap(returningColumns[i]));
      }
    }
    return database().select(Row.class, announce(sb.sql()), sb.args());
  }

  private static String formatVectorLiteral(float[] embedding) {
    if (embedding.length == 0) {
      throw new IllegalArgumentException("embedding vector must not be empty");
    }
    StringBuilder sb = new StringBuilder(embedding.length * 8 + 2).append('[');
    for (int i = 0; i < embedding.length; i++) {
      if (i > 0) {
        sb.append(',');
      }
      sb.append(embedding[i]);
    }
    return sb.append(']').toString();
  }

  private Query join(String kind, String table, String first, String operator, String second) {
    String quoted = grammar.wrapTable(table);
    String op = Grammar.operator(operator);
    String a = grammar.wrap(first);
    String b = grammar.wrap(second);
    joins = part(joins).append(kind).append(quoted).append(" on ").append(a).append(' ').append(op)
        .append(' ').append(b);
    return this;
  }

  // ---- Locks -----------------------------------------------------------------------------

  /// `for update`, inside a transaction. Ignored on SQLite, which locks the whole database.
  public Query lockForUpdate() {
    lock = grammar.lockForUpdate();
    return this;
  }

  /// `for update skip locked`, inside a transaction; ignored on SQLite.
  public Query lockForUpdateSkipLocked() {
    lock = grammar.lockForUpdateSkipLocked();
    return this;
  }

  /// `for update nowait`, inside a transaction; ignored on SQLite.
  public Query lockForUpdateNoWait() {
    lock = grammar.lockForUpdateNoWait();
    return this;
  }

  /// `for share` (`lock in share mode` on MySQL and MariaDB). Ignored on SQLite.
  public Query sharedLock() {
    lock = grammar.sharedLock();
    return this;
  }

  /// `for share skip locked`, inside a transaction; ignored on SQLite.
  public Query sharedLockSkipLocked() {
    lock = grammar.sharedLockSkipLocked();
    return this;
  }

  /// `for share nowait`, inside a transaction; ignored on SQLite.
  public Query sharedLockNoWait() {
    lock = grammar.sharedLockNoWait();
    return this;
  }

  // ---- Read ------------------------------------------------------------------------------

  /// Every row as `type` (a record, `Row`, or a scalar type); an empty list when none match.
  public <T> List<T> get(Class<T> type) {
    return get(RowMapper.of(type));
  }

  public <T extends @Nullable Object> List<T> get(RowMapper<T> mapper) {
    return run(mapper, grammar.select(this));
  }

  /// The first row; [NotFoundException] (a 404 in a handler) when there is none.
  public <T> T first(Class<T> type) {
    return first(RowMapper.of(type));
  }

  public <T extends @Nullable Object> T first(RowMapper<T> mapper) {
    return one(mapper, grammar.select(this, 1));
  }

  /// The first row, or `null` when there is none.
  public <T> @Nullable T firstOrNull(Class<T> type) {
    return firstOrNull(RowMapper.of(type));
  }

  public <T extends @Nullable Object> @Nullable T firstOrNull(RowMapper<T> mapper) {
    List<T> rows = run(mapper, grammar.select(this, 1));
    return rows.isEmpty() ? null : rows.getFirst();
  }

  /// The row whose `id` is `id`; [NotFoundException] when there is none.
  public <T> T find(Class<T> type, Object id) {
    return find(RowMapper.of(type), id);
  }

  public <T extends @Nullable Object> T find(RowMapper<T> mapper, Object id) {
    whereEq(reference + ".id", id);
    return first(mapper);
  }

  /// The only matching row: [NotFoundException] when there is none, [MultipleRowsException]
  /// when there are several.
  public <T> T sole(Class<T> type) {
    return sole(RowMapper.of(type));
  }

  public <T extends @Nullable Object> T sole(RowMapper<T> mapper) {
    List<T> rows = run(mapper, grammar.select(this, 2));
    if (rows.isEmpty()) {
      throw new NotFoundException();
    }
    if (rows.size() > 1) {
      throw new MultipleRowsException();
    }
    return rows.getFirst();
  }

  /// One column of the first row; [NotFoundException] when there is no row. A `NULL` is an
  /// error here; read nullable columns with `value(row -> row.get(0, type), column)`.
  public <V> V value(Class<V> type, String column) {
    return value(RowMapper.of(type), column);
  }

  public <V extends @Nullable Object> V value(RowMapper<V> mapper, String column) {
    return one(mapper, grammar.column(this, column, 1));
  }

  /// One column of every row; an empty list when none match. A `NULL` is an error here; use
  /// `pluck(row -> row.get(0, type), column)` for nullable columns.
  public <V> List<V> pluck(Class<V> type, String column) {
    return pluck(RowMapper.of(type), column);
  }

  public <V extends @Nullable Object> List<V> pluck(RowMapper<V> mapper, String column) {
    return run(mapper, grammar.column(this, column, limit));
  }

  /// Whether any row matches.
  public boolean exists() {
    return one(RowMapper.of(Boolean.class), grammar.exists(this));
  }

  // ---- Aggregates ------------------------------------------------------------------------
  // Aggregates ignore the query's order, limit, offset and lock.

  /// The number of matching rows. For a grouped or distinct query, the number of rows it
  /// returns.
  public long count() {
    boolean wrapped = distinct || !groups().isEmpty() || !havings().isEmpty()
        || (unions != null && !unions.isEmpty());
    SqlBuilder sql = wrapped ? grammar.countRows(this) : grammar.aggregate(this, "count(*)");
    return one(RowMapper.of(Long.class), sql);
  }

  /// The number of distinct non-null values of `column`.
  public long countDistinct(String column) {
    SqlBuilder sql = grammar.aggregate(this, "count(distinct " + grammar.wrap(column) + ")");
    return one(RowMapper.of(Long.class), sql);
  }

  /// The sum of `column` as `type` (such as `Long` or `BigDecimal`); zero when no rows match.
  public <T> T sum(Class<T> type, String column) {
    SqlBuilder sql = grammar.aggregate(this, "coalesce(sum(" + grammar.wrap(column) + "), 0)");
    return one(RowMapper.of(type), sql);
  }

  /// The average of `column`; null when no rows match.
  public <T> @Nullable T avg(Class<T> type, String column) {
    return nullableAggregate(type, "avg(", column);
  }

  /// The smallest value of `column`; null when no rows match.
  public <T> @Nullable T min(Class<T> type, String column) {
    return nullableAggregate(type, "min(", column);
  }

  /// The largest value of `column`; null when no rows match.
  public <T> @Nullable T max(Class<T> type, String column) {
    return nullableAggregate(type, "max(", column);
  }

  private <T> @Nullable T nullableAggregate(Class<T> type, String function, String column) {
    SqlBuilder sql = grammar.aggregate(this, function + grammar.wrap(column) + ")");
    RowMapper<@Nullable T> mapper = row -> row.get(0, type);
    return one(mapper, sql);
  }

  // ---- Chunks ----------------------------------------------------------------------------

  /// Reads matching rows in pages of `size`, ordered by `column` (a unique key such as `id`),
  /// and hands each page to `action`. Each page is its own query, `column > last key seen`, so
  /// rows changed or deleted by `action` do not shift later pages. The query's own order,
  /// limit and offset are replaced; `column` must be among the selected columns.
  public <T> void chunkById(Class<T> type, int size, String column, Consumer<List<T>> action) {
    chunkById(RowMapper.of(type), size, column, action);
  }

  public <T extends @Nullable Object> void chunkById(
      RowMapper<T> mapper, int size, String column, Consumer<List<T>> action) {
    checkPageSize(size);
    String quoted = grammar.wrap(column);
    KeyedMapper<T> keyed = new KeyedMapper<>(mapper, column);
    boolean first = true;
    while (true) {
      List<T> page = page(keyed, quoted, size, first);
      first = false;
      if (page.isEmpty()) {
        return;
      }
      action.accept(page);
      if (page.size() < size) {
        return;
      }
    }
  }

  /// The matching rows as a lazy stream, read in pages of `size` by `column` as
  /// [#chunkById(Class, int, String, Consumer)] does. A page is read only when the stream
  /// needs it, and no connection is held between pages.
  public <T> Stream<T> lazyById(Class<T> type, int size, String column) {
    return lazyById(RowMapper.of(type), size, column);
  }

  public <T extends @Nullable Object> Stream<T> lazyById(
      RowMapper<T> mapper, int size, String column) {
    checkPageSize(size);
    String quoted = grammar.wrap(column);
    KeyedMapper<T> keyed = new KeyedMapper<>(mapper, column);
    return StreamSupport.stream(new PageSpliterator<>(this, keyed, quoted, size), false);
  }

  /// The page after the last key `mapper` saw; the first page when `first`.
  <T extends @Nullable Object> List<T> page(
      KeyedMapper<T> mapper, String quotedColumn, int size, boolean first) {
    return run(mapper, grammar.pageAfter(this, quotedColumn, mapper.lastKey(), first, size));
  }

  private static void checkPageSize(int size) {
    if (size < 1) {
      throw new IllegalArgumentException("page size must be at least 1");
    }
  }

  // ---- Pages -----------------------------------------------------------------------------

  /// One page of rows as `type`, with the total: runs the count (through [#count()], so
  /// grouping and distinct are counted right), then the page's rows, unless the page starts
  /// past the last row, as it does for every page of an empty result.
  ///
  /// ```java
  /// Paginator<Subscriber> page = DB.table("subscribers").orderBy("email")
  ///     .paginate(Subscriber.class, Page.fromRequest(15));
  /// ```
  public <T> Paginator<T> paginate(Class<T> type, Page page) {
    return paginate(RowMapper.of(type), page);
  }

  /// [#paginate(Class, Page)] with rows mapped by `mapper`.
  public <T extends @Nullable Object> Paginator<T> paginate(RowMapper<T> mapper, Page page) {
    long total = count();
    List<T> items = total > page.offset() ? rowsOf(mapper, page.size(), page.offset()) : List.of();
    return Paginator.of(items, total, page);
  }

  /// One page of rows as `type`, without the total: a single query reading one row more than
  /// the page holds, to know whether another page follows.
  public <T> SimplePaginator<T> simplePaginate(Class<T> type, Page page) {
    return simplePaginate(RowMapper.of(type), page);
  }

  /// [#simplePaginate(Class, Page)] with rows mapped by `mapper`.
  public <T extends @Nullable Object> SimplePaginator<T> simplePaginate(
      RowMapper<T> mapper, Page page) {
    List<T> rows = rowsOf(mapper, page.size() + 1, page.offset());
    boolean more = rows.size() > page.size();
    if (more) {
      rows.removeLast();
    }
    return SimplePaginator.of(rows, more, page);
  }

  /// Keyset-paginated slice of rows as `type`, using this query's `ORDER BY` columns without
  /// `OFFSET` or `COUNT(*)`. Requires at least one structured `orderBy`/`orderByDesc`/`latest`/`oldest`.
  public <T> CursorPaginator<T> cursorPaginate(Class<T> type, CursorPage page) {
    return cursorPaginate(RowMapper.of(type), page);
  }

  /// [#cursorPaginate(Class, CursorPage)] with rows mapped by `mapper`.
  public <T extends @Nullable Object> CursorPaginator<T> cursorPaginate(
      RowMapper<T> mapper, CursorPage page) {
    if (hasUnstructuredOrder) {
      throw new IllegalStateException(
          "cursorPaginate does not support raw or random orderBy clauses");
    }
    if (orderSpecs == null || orderSpecs.isEmpty()) {
      throw new IllegalStateException(
          "cursorPaginate requires at least one orderBy/orderByDesc/latest/oldest column");
    }
    Cursor cursor = page.cursor();
    boolean reverse = cursor != null && !cursor.pointsToNextItems();
    List<@Nullable Object> cursorValues = null;
    if (cursor != null) {
      cursorValues = new ArrayList<>(orderSpecs.size());
      for (OrderSpec spec : orderSpecs) {
        if (!cursor.parameters().containsKey(spec.column())) {
          throw new IllegalArgumentException(
              "cursor is missing order column '" + spec.column() + "'");
        }
        cursorValues.add(cursor.parameter(spec.column()));
      }
    }
    CursorMapper<T> cursorMapper = new CursorMapper<>(mapper, orderSpecs, page.size());
    List<T> rows = run(cursorMapper, grammar.cursorPage(this, orderSpecs, cursorValues, reverse, page.size() + 1));
    boolean hasMore = rows.size() > page.size();
    if (hasMore) {
      rows.removeLast();
    }
    Map<String, @Nullable Object> firstParams = cursorMapper.firstParams();
    Map<String, @Nullable Object> lastParams = cursorMapper.lastParams();
    if (reverse) {
      Collections.reverse(rows);
      Map<String, @Nullable Object> tmp = firstParams;
      firstParams = lastParams;
      lastParams = tmp;
    }
    Cursor nextCursor;
    Cursor prevCursor;
    if (rows.isEmpty()) {
      nextCursor = null;
      prevCursor = null;
    } else if (reverse) {
      nextCursor = lastParams == null ? null : Cursor.of(lastParams, true);
      prevCursor = hasMore && firstParams != null ? Cursor.of(firstParams, false) : null;
    } else {
      nextCursor = hasMore && lastParams != null ? Cursor.of(lastParams, true) : null;
      prevCursor = cursor != null && firstParams != null ? Cursor.of(firstParams, false) : null;
    }
    return CursorPaginator.of(rows, page, nextCursor, prevCursor);
  }

  /// The rows of one page, in a new list. The query's own limit and offset are restored
  /// after.
  private <T extends @Nullable Object> List<T> rowsOf(RowMapper<T> mapper, int size, long from) {
    int savedLimit = limit;
    long savedOffset = offset;
    limit = size;
    offset = from;
    try {
      return run(mapper, grammar.select(this));
    } finally {
      limit = savedLimit;
      offset = savedOffset;
    }
  }

  // ---- Write -----------------------------------------------------------------------------

  /// Inserts rows, all with the same columns. Values may be `DB.raw(...)`.
  public void insert(Values... rows) {
    if (rows.length > 0) {
      exec(grammar.insert(this, Arrays.asList(rows), false));
    }
  }

  /// Inserts one row and returns its generated `id`.
  public long insertGetId(Values row) {
    SqlBuilder sql = grammar.insertGetId(this, row);
    if (grammar.dialect() == Dialect.POSTGRES) {
      return one(RowMapper.of(Long.class), sql);
    }
    return exec(sql).lastInsertId();
  }

  /// Inserts rows, skipping any that would break a unique key; returns how many were
  /// inserted.
  public long insertOrIgnore(Values... rows) {
    if (rows.length == 0) {
      return 0;
    }
    return exec(grammar.insert(this, Arrays.asList(rows), true)).rowsAffected();
  }

  /// Inserts one row unless its key is taken, and returns whether it did: of several callers at
  /// the same moment, one gets `true`. Unlike [#insertOrIgnore(Values...)] on MySQL, any other
  /// problem, such as a value that is too long, still throws.
  public boolean insertIfAbsent(Values row) {
    if (grammar.dialect() != Dialect.MYSQL && grammar.dialect() != Dialect.MARIADB) {
      return insertOrIgnore(row) > 0;
    }
    for (int attempt = 1; ; attempt++) {
      try {
        insert(row);
        return true;
      } catch (QueryException e) {
        if (e.failure() == DatabaseFailure.UNIQUE_VIOLATION) {
          return false;
        }
        // MySQL may pick even a single insert to end a deadlock.
        if (e.failure() != DatabaseFailure.DEADLOCK || attempt == 5 || database().inTransaction()) {
          throw e;
        }
      }
    }
  }

  /// Inserts rows, or updates `updateColumns` of rows whose `uniqueBy` columns already exist
  /// (null updates every inserted column not in `uniqueBy`; an empty list only inserts new
  /// rows). Returns the rows affected as the database counts them (MySQL counts an update as
  /// 2). MySQL and MariaDB use the table's unique keys and ignore `uniqueBy`.
  public long upsert(
      List<Values> rows, List<String> uniqueBy, @Nullable List<String> updateColumns) {
    if (rows.isEmpty()) {
      return 0;
    }
    if (uniqueBy.isEmpty()) {
      throw new IllegalArgumentException("upsert needs at least one unique column");
    }
    List<String> update =
        updateColumns != null ? updateColumns : otherColumns(rows.getFirst(), uniqueBy);
    if (update.isEmpty()) {
      return exec(grammar.insert(this, rows, true)).rowsAffected();
    }
    return exec(grammar.upsert(this, rows, uniqueBy, update)).rowsAffected();
  }

  private static List<String> otherColumns(Values row, List<String> excluded) {
    List<String> columns = new ArrayList<>(row.size());
    for (int i = 0; i < row.size(); i++) {
      if (!excluded.contains(row.column(i))) {
        columns.add(row.column(i));
      }
    }
    return columns;
  }

  /// Updates the rows matching `attributes` with `values`, or inserts `attributes` plus
  /// `values` when none match. The `attributes` are added to this query's wheres.
  public void updateOrInsert(Values attributes, Values values) {
    for (int i = 0; i < attributes.size(); i++) {
      whereEq(attributes.column(i), attributes.value(i));
    }
    if (!exists()) {
      insert(attributes.with(values));
    } else if (!values.isEmpty()) {
      update(values);
    }
  }

  /// Updates the matching rows; returns how many changed. Values may be
  /// `DB.raw("votes + ?", 1)`. Joins, limit and offset are not supported here.
  public long update(Values values) {
    return exec(grammar.update(this, values)).rowsAffected();
  }

  /// Adds `amount` to `column` of the matching rows; returns how many changed.
  public long increment(String column, Number amount) {
    return step(column, " + ?", amount);
  }

  /// Adds 1 to `column` of the matching rows.
  public long increment(String column) {
    return step(column, " + ?", 1);
  }

  /// Subtracts `amount` from `column` of the matching rows; returns how many changed.
  public long decrement(String column, Number amount) {
    return step(column, " - ?", amount);
  }

  /// Subtracts 1 from `column` of the matching rows.
  public long decrement(String column) {
    return step(column, " - ?", 1);
  }

  private long step(String column, String operation, Number amount) {
    return update(Values.of(column, Raw.of(grammar.wrap(column) + operation, amount)));
  }

  /// Deletes the matching rows; returns how many. Joins, limit and offset are not supported.
  public long delete() {
    return exec(grammar.delete(this)).rowsAffected();
  }

  /// Empties the table and restarts its ids. On SQLite, which has no `truncate`, this deletes
  /// every row and clears the table's `sqlite_sequence` entry.
  public void truncate() {
    Database database = database();
    database.exec(announce(grammar.truncate(this)));
    if (grammar.dialect() == Dialect.SQLITE
        && database.selectOne(Boolean.class, announce(Grammar.SQLITE_HAS_SEQUENCE))) {
      database.exec(announce(Grammar.SQLITE_RESET_SEQUENCE), table);
    }
  }

  // ---- Debug -----------------------------------------------------------------------------

  /// The select this query would run, with its bound values.
  public Sql toSql() {
    return grammar.select(this).toSql();
  }

  /// The insert [#insert(Values...)] would run for `rows`, with its bound values.
  public Sql toInsertSql(Values... rows) {
    if (rows.length == 0) {
      throw new IllegalArgumentException("an insert needs at least one row");
    }
    return grammar.insert(this, Arrays.asList(rows), false).toSql();
  }

  /// The update [#update(Values)] would run, with its bound values.
  public Sql toUpdateSql(Values values) {
    return grammar.update(this, values).toSql();
  }

  /// The delete [#delete()] would run, with its bound values.
  public Sql toDeleteSql() {
    return grammar.delete(this).toSql();
  }

  // ---- Running ---------------------------------------------------------------------------

  private Database database() {
    if (db == null) {
      throw new IllegalStateException("this query has no database to run on");
    }
    return db;
  }

  private <T extends @Nullable Object> List<T> run(RowMapper<T> mapper, SqlBuilder sql) {
    return database().select(mapper, announce(sql.sql()), sql.args());
  }

  /// The first row; [NotFoundException] when there is none.
  private <T extends @Nullable Object> T one(RowMapper<T> mapper, SqlBuilder sql) {
    return database().selectOne(mapper, announce(sql.sql()), sql.args());
  }

  private ExecResult exec(SqlBuilder sql) {
    return database().exec(announce(sql.sql()), sql.args());
  }

  /// Tells the listener, if any, that `sql` is about to run, and returns it.
  private String announce(String sql) {
    Consumer<String> l = listener;
    if (l != null) {
      l.accept(sql);
    }
    return sql;
  }

  // ---- For the grammar -------------------------------------------------------------------

  String table() {
    return table;
  }

  /// The table as given, with its alias.
  String tableName() {
    return tableName;
  }

  @Nullable SqlBuilder fromSub() {
    return fromSub;
  }

  @Nullable List<UnionClause> unions() {
    return unions;
  }

  /// Structured `ORDER BY` specs recorded by `orderBy`/`orderByDesc`/`latest`/`oldest`.
  public List<OrderSpec> orderSpecs() {
    return orderSpecs == null ? List.of() : List.copyOf(orderSpecs);
  }

  public boolean hasUnstructuredOrder() {
    return hasUnstructuredOrder;
  }

  // The parts, for reading only: an unmade part is the shared empty one.

  SqlBuilder columns() {
    return read(columns);
  }

  SqlBuilder joins() {
    return read(joins);
  }

  SqlBuilder wheres() {
    return read(wheres);
  }

  SqlBuilder groups() {
    return read(groups);
  }

  SqlBuilder havings() {
    return read(havings);
  }

  SqlBuilder orders() {
    return read(orders);
  }

  private static SqlBuilder read(@Nullable SqlBuilder part) {
    return part != null ? part : SqlBuilder.EMPTY;
  }

  /// About the length of a statement of this query: its parts, the table and the keywords
  /// around them (`select`, `from`, `where`, a limit and an offset, quotes), to size the
  /// statement so its text is neither copied as it grows nor much longer than it needs.
  int textLength() {
    int total = 48 + tableName.length() + lock.length() + length(fromSub) + length(columns)
        + length(joins) + length(wheres) + keyword(groups) + keyword(havings) + keyword(orders);
    if (unions != null) {
      for (UnionClause u : unions) {
        total += u.sql().length() + 16;
      }
    }
    return total;
  }

  /// A part's length with the keyword before it (` group by `, ` having `, ` order by `).
  private static int keyword(@Nullable SqlBuilder part) {
    return part == null ? 0 : part.length() + 10;
  }

  /// The number of values bound by every part.
  int argCount() {
    int total = args(fromSub) + args(columns) + args(joins) + args(wheres) + args(groups)
        + args(havings) + args(orders);
    if (unions != null) {
      for (UnionClause u : unions) {
        total += u.sql().argCount();
      }
    }
    return total;
  }

  private static int length(@Nullable SqlBuilder part) {
    return part == null ? 0 : part.length();
  }

  private static int args(@Nullable SqlBuilder part) {
    return part == null ? 0 : part.argCount();
  }

  boolean isDistinct() {
    return distinct;
  }

  int limitValue() {
    return limit;
  }

  long offsetValue() {
    return offset;
  }

  String lock() {
    return lock;
  }
}
