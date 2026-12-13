package io.belac.larajava.database.query;

import io.belac.larajava.database.Dialect;
import io.belac.larajava.database.Identifiers;
import io.belac.larajava.database.Values;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// Writes the SQL of a [Query] for one [Dialect]. There is one instance per dialect, shared
/// and immutable.
///
/// Names are checked by [Identifiers] and quoted; every value becomes a bound `?`.
final class Grammar {

  private static final Grammar POSTGRES = new Grammar(Dialect.POSTGRES);
  private static final Grammar MYSQL = new Grammar(Dialect.MYSQL);
  private static final Grammar MARIADB = new Grammar(Dialect.MARIADB);
  private static final Grammar SQLITE = new Grammar(Dialect.SQLITE);

  /// Whether SQLite has its id counter table, which exists once an `autoincrement` table does.
  static final String SQLITE_HAS_SEQUENCE =
      "select exists(select 1 from sqlite_master"
          + " where type = 'table' and name = 'sqlite_sequence')";

  /// Restarts one table's `autoincrement` counter on SQLite.
  static final String SQLITE_RESET_SEQUENCE = "delete from sqlite_sequence where name = ?";

  private final Dialect dialect;
  private final char quote;
  private final boolean mysql;
  private final String aggregateAlias;
  private final String existsAlias;

  private Grammar(Dialect dialect) {
    this.dialect = dialect;
    this.quote = dialect.identifierQuote();
    this.mysql = dialect == Dialect.MYSQL || dialect == Dialect.MARIADB;
    this.aggregateAlias = " as " + Identifiers.quote(dialect, "aggregate");
    this.existsAlias = " as " + Identifiers.quote(dialect, "exists");
  }

  static Grammar of(Dialect dialect) {
    return switch (dialect) {
      case POSTGRES -> POSTGRES;
      case MYSQL -> MYSQL;
      case MARIADB -> MARIADB;
      case SQLITE -> SQLITE;
    };
  }

  Dialect dialect() {
    return dialect;
  }

  // ---- Names and operators ---------------------------------------------------------------

  /// A quoted column or table name: `users.id` → `"users"."id"`.
  String wrap(String name) {
    return Identifiers.quote(dialect, name);
  }

  /// Writes a column or table name quoted, straight into `out`: `users.id` → `"users"."id"`.
  /// Throws [IllegalArgumentException] for an invalid name, before writing anything.
  SqlBuilder name(SqlBuilder out, String name) {
    Identifiers.check(name);
    return out.quoted(quote, name);
  }

  /// Writes a select-list column: `*`, `table.*`, `column`, `table.column`, or any of the last
  /// two followed by ` as alias`.
  SqlBuilder select(SqlBuilder out, String column) {
    if (column.equals("*")) {
      return out.append('*');
    }
    if (column.endsWith(".*")) {
      String table = column.substring(0, column.length() - 2);
      if (table.indexOf('.') >= 0) {
        throw invalid(column);
      }
      return name(out, table).append(".*");
    }
    return aliased(out, column);
  }

  /// A table name, optionally ` as alias`: `posts as p` → `"posts" as "p"`.
  String wrapTable(String table) {
    return wrapAliased(table);
  }

  /// Throws what [#table(SqlBuilder, String)] would throw for `table`, writing nothing.
  void checkTable(String table) {
    int as = aliasAt(table);
    if (as < 0) {
      Identifiers.check(table);
    } else {
      wrapAliased(table);
    }
  }

  /// Writes a table name, optionally ` as alias`.
  SqlBuilder table(SqlBuilder out, String table) {
    return aliased(out, table);
  }

  private SqlBuilder aliased(SqlBuilder out, String name) {
    int as = aliasAt(name);
    if (as < 0) {
      return name(out, name);
    }
    String alias = name.substring(as + 4);
    if (alias.indexOf('.') >= 0 || !Identifiers.isValid(alias)) {
      throw invalid(name);
    }
    name(out, name.substring(0, as)).append(" as ");
    return name(out, alias);
  }

  private String wrapAliased(String name) {
    int as = aliasAt(name);
    if (as < 0) {
      return wrap(name);
    }
    String alias = name.substring(as + 4);
    if (alias.indexOf('.') >= 0 || !Identifiers.isValid(alias)) {
      throw invalid(name);
    }
    return wrap(name.substring(0, as)) + " as " + wrap(alias);
  }

  /// Where ` as ` (or ` AS `) starts in `name`, or -1.
  static int aliasAt(String name) {
    int at = name.indexOf(" as ");
    return at >= 0 ? at : name.indexOf(" AS ");
  }

  /// The table a name refers to: `posts as p` → `posts`.
  static String baseTable(String table) {
    int as = aliasAt(table);
    return as < 0 ? table : table.substring(0, as);
  }

  /// The name the query refers to the table by: `posts as p` → `p`.
  static String tableReference(String table) {
    int as = aliasAt(table);
    return as < 0 ? table : table.substring(as + 4);
  }

  private static IllegalArgumentException invalid(String name) {
    return new IllegalArgumentException(
        "'" + name + "' is not a valid name: use letters, digits and _, optionally as "
            + "table.column, table.* or name as alias");
  }

  /// The operator in canonical form, or [IllegalArgumentException] if it is not one of `=`,
  /// `!=`, `<>`, `<`, `<=`, `>`, `>=`, `like`, `not like`.
  static String operator(String op) {
    return switch (op) {
      case "=", "!=", "<>", "<", "<=", ">", ">=", "like", "not like" -> op;
      case "LIKE", "Like" -> "like";
      case "NOT LIKE", "Not Like", "not LIKE", "NOT like" -> "not like";
      default -> throw new IllegalArgumentException(
          "operator '" + op + "' is not allowed: use =, !=, <>, <, <=, >, >=, like or not like");
    };
  }

  // ---- Fragments the query writes as it is built -----------------------------------------

  /// A `like` test with the case sensitivity asked for, whatever the database's default:
  ///
  /// - PostgreSQL: `like` is case-sensitive, `ilike` is not.
  /// - MySQL and MariaDB: `like` follows the column's collation (case-insensitive by default);
  ///   `like binary` compares bytes, so it is case-sensitive.
  /// - SQLite: `like` ignores the case of ASCII letters only. There is no per-expression
  ///   case-sensitive `like` (the `case_sensitive_like` pragma would change it for the whole
  ///   connection), so a case-sensitive test uses `glob`, with the pattern rewritten from
  ///   `like` to `glob` syntax: `%` → `*`, `_` → `?`, and `*`, `?`, `[` escaped as `[*]`,
  ///   `[?]`, `[[]`. The rewritten pattern is still bound, never inlined.
  void like(
      SqlBuilder out, String quotedColumn, String pattern, boolean caseSensitive,
      boolean negate) {
    out.append(quotedColumn).append(negate ? " not " : " ");
    switch (dialect) {
      case POSTGRES -> out.append(caseSensitive ? "like " : "ilike ").value(pattern);
      case MYSQL, MARIADB -> out.append(caseSensitive ? "like binary " : "like ").value(pattern);
      case SQLITE -> {
        if (caseSensitive) {
          out.append("glob ").value(likeToGlob(pattern));
        } else {
          out.append("like ").value(pattern);
          if (pattern.indexOf('\\') >= 0) {
            out.append(" escape '\\'");
          }
        }
      }
    }
  }

  static String likeToGlob(String pattern) {
    StringBuilder sb = new StringBuilder(pattern.length() + 8);
    for (int i = 0; i < pattern.length(); i++) {
      char c = pattern.charAt(i);
      if (c == '\\' && i + 1 < pattern.length()) {
        char next = pattern.charAt(++i);
        switch (next) {
          case '*' -> sb.append("[*]");
          case '?' -> sb.append("[?]");
          case '[' -> sb.append("[[]");
          default -> sb.append(next);
        }
        continue;
      }
      switch (c) {
        case '%' -> sb.append('*');
        case '_' -> sb.append('?');
        case '*' -> sb.append("[*]");
        case '?' -> sb.append("[?]");
        case '[' -> sb.append("[[]");
        default -> sb.append(c);
      }
    }
    return sb.toString();
  }

  String randomOrder() {
    return mysql ? "rand()" : "random()";
  }

  /// The suffix of `lockForUpdate()`; nothing on SQLite, which locks the whole database.
  String lockForUpdate() {
    return dialect == Dialect.SQLITE ? "" : " for update";
  }

  /// `for update skip locked`; nothing on SQLite.
  String lockForUpdateSkipLocked() {
    return dialect == Dialect.SQLITE ? "" : " for update skip locked";
  }

  /// `for update nowait`; nothing on SQLite.
  String lockForUpdateNoWait() {
    return dialect == Dialect.SQLITE ? "" : " for update nowait";
  }

  /// The suffix of `sharedLock()`; nothing on SQLite.
  String sharedLock() {
    return switch (dialect) {
      case POSTGRES -> " for share";
      case MYSQL, MARIADB -> " lock in share mode";
      case SQLITE -> "";
    };
  }

  /// `for share skip locked`; nothing on SQLite.
  String sharedLockSkipLocked() {
    return dialect == Dialect.SQLITE ? "" : " for share skip locked";
  }

  /// `for share nowait`; nothing on SQLite.
  String sharedLockNoWait() {
    return dialect == Dialect.SQLITE ? "" : " for share nowait";
  }

  // ---- Reads -----------------------------------------------------------------------------

  /// The query as built.
  SqlBuilder select(Query q) {
    return select(q, q.limitValue());
  }

  /// The query with its limit replaced by `limit` (for `first`, `sole`).
  SqlBuilder select(Query q, int limit) {
    SqlBuilder out = statement(q, limitArgs(limit, q.offsetValue()));
    selectInto(out, q, limit);
    return out;
  }

  private void selectInto(SqlBuilder out, Query q, int limit) {
    List<UnionClause> unions = q.unions();
    if (unions != null && !unions.isEmpty()) {
      boolean parenArms = dialect != Dialect.SQLITE;
      if (parenArms) {
        out.append('(');
      }
      selectBase(out, q);
      if (parenArms) {
        out.append(')');
      }
      for (UnionClause u : unions) {
        out.append(u.all() ? " union all " : " union ");
        if (parenArms) {
          out.append('(').append(u.sql()).append(')');
        } else {
          out.append(u.sql());
        }
      }
      orders(out, q);
      limitOffset(out, limit, q.offsetValue());
      out.append(q.lock());
      return;
    }
    selectBase(out, q);
    orders(out, q);
    limitOffset(out, limit, q.offsetValue());
    out.append(q.lock());
  }

  private void selectBase(SqlBuilder out, Query q) {
    out.append(q.isDistinct() ? "select distinct " : "select ");
    if (q.columns().isEmpty()) {
      out.append('*');
    } else {
      out.append(q.columns());
    }
    from(out, q, null, null);
  }

  /// One column of the query's rows (for `value` and `pluck`).
  SqlBuilder column(Query q, String column, int limit) {
    SqlBuilder out = statement(q, limitArgs(limit, q.offsetValue()));
    List<UnionClause> unions = q.unions();
    if (unions != null && !unions.isEmpty()) {
      boolean parenArms = dialect != Dialect.SQLITE;
      if (parenArms) {
        out.append('(');
      }
      select(out.append(q.isDistinct() ? "select distinct " : "select "), column);
      from(out, q, null, null);
      if (parenArms) {
        out.append(')');
      }
      for (UnionClause u : unions) {
        out.append(u.all() ? " union all " : " union ");
        if (parenArms) {
          out.append('(').append(u.sql()).append(')');
        } else {
          out.append(u.sql());
        }
      }
      orders(out, q);
      limitOffset(out, limit, q.offsetValue());
      out.append(q.lock());
      return out;
    }
    select(out.append(q.isDistinct() ? "select distinct " : "select "), column);
    from(out, q, null, null);
    orders(out, q);
    limitOffset(out, limit, q.offsetValue());
    out.append(q.lock());
    return out;
  }

  /// `select exists(…) as "exists"`.
  SqlBuilder exists(Query q) {
    SqlBuilder out =
        statement(q, limitArgs(q.limitValue(), q.offsetValue()), 16 + existsAlias.length());
    out.append("select exists(");
    selectInto(out, q, q.limitValue());
    return out.append(')').append(existsAlias);
  }

  /// `select <expression> as "aggregate"` over the query's rows, without its order, limit,
  /// offset and lock. A count over a grouped or distinct query counts the rows that query
  /// returns, through a subquery.
  SqlBuilder aggregate(Query q, String expression) {
    SqlBuilder out = statement(q, 0, expression.length() + aggregateAlias.length());
    out.append("select ").append(expression).append(aggregateAlias);
    from(out, q, null, null);
    return out;
  }

  /// `select count(*)` of the rows a grouped, distinct, or unioned query returns.
  SqlBuilder countRows(Query q) {
    SqlBuilder out = statement(q, 0, 64);
    out.append("select count(*)").append(aggregateAlias).append(" from (");
    List<UnionClause> unions = q.unions();
    if (unions != null && !unions.isEmpty()) {
      selectInto(out, q, -1);
    } else {
      selectBase(out, q);
    }
    return out.append(") as ").append(wrap("aggregate_table"));
  }

  /// One page for `chunkById`/`lazyById`: the query's wheres and `key > after` (left out on
  /// the first page, when `after` is null), ordered by `key`, at most `size` rows. The query's
  /// own order, limit and offset are replaced.
  SqlBuilder pageAfter(Query q, String quotedKey, @Nullable Object after, boolean first, int size) {
    SqlBuilder out = statement(q, first ? 1 : 2);
    out.append(q.isDistinct() ? "select distinct " : "select ");
    if (q.columns().isEmpty()) {
      out.append('*');
    } else {
      out.append(q.columns());
    }
    from(out, q, first ? null : quotedKey, after);
    out.append(" order by ").append(quotedKey).append(" asc");
    limitOffset(out, size, -1);
    return out.append(q.lock());
  }

  /// One keyset page for `cursorPaginate`: applies the cursor comparison across `orders`,
  /// orders in forward or reversed direction, and limits to `size + 1` rows.
  SqlBuilder cursorPage(
      Query q,
      List<OrderSpec> orders,
      @Nullable List<@Nullable Object> cursorValues,
      boolean reverse,
      int limit) {
    SqlBuilder out = statement(q, (cursorValues == null ? 0 : orders.size() * 2) + 1, 64);
    out.append(q.isDistinct() ? "select distinct " : "select ");
    if (q.columns().isEmpty()) {
      out.append('*');
    } else {
      out.append(q.columns());
    }
    SqlBuilder sub = q.fromSub();
    if (sub != null) {
      out.append(" from (").append(sub).append(") as ").append(wrap(q.table()));
    } else {
      table(out.append(" from "), q.tableName());
    }
    if (!q.joins().isEmpty()) {
      out.append(q.joins());
    }
    boolean hasWheres = !q.wheres().isEmpty();
    if (cursorValues != null) {
      out.append(" where ");
      if (hasWheres) {
        out.append('(').append(q.wheres()).append(") and (");
      }
      appendCursorCondition(out, orders, cursorValues, reverse, 0);
      if (hasWheres) {
        out.append(')');
      }
    } else if (hasWheres) {
      out.append(" where ").append(q.wheres());
    }
    if (!q.groups().isEmpty()) {
      out.append(" group by ").append(q.groups());
    }
    if (!q.havings().isEmpty()) {
      out.append(" having ").append(q.havings());
    }
    out.append(" order by ");
    for (int i = 0; i < orders.size(); i++) {
      if (i > 0) {
        out.append(", ");
      }
      OrderSpec spec = orders.get(i);
      boolean asc = reverse ? !spec.ascending() : spec.ascending();
      name(out, spec.column()).append(asc ? " asc" : " desc");
    }
    limitOffset(out, limit, -1);
    return out.append(q.lock());
  }

  private void appendCursorCondition(
      SqlBuilder out,
      List<OrderSpec> orders,
      List<@Nullable Object> values,
      boolean reverse,
      int index) {
    OrderSpec spec = orders.get(index);
    boolean asc = reverse ? !spec.ascending() : spec.ascending();
    String op = asc ? " > " : " < ";
    Object value = values.get(index);
    if (index == orders.size() - 1) {
      name(out, spec.column()).append(op).value(value);
      return;
    }
    out.append('(');
    name(out, spec.column()).append(op).value(value);
    out.append(" or (");
    name(out, spec.column()).append(" = ").value(value).append(" and ");
    appendCursorCondition(out, orders, values, reverse, index + 1);
    out.append("))");
  }

  /// A builder for a statement on `q`, sized for its parts so the text is not copied as it
  /// grows and the values can go to the database without a copy.
  private static SqlBuilder statement(Query q, int moreArgs) {
    return statement(q, moreArgs, 0);
  }

  /// [#statement(Query, int)] with `moreText` characters besides the query's own.
  private static SqlBuilder statement(Query q, int moreArgs, int moreText) {
    return new SqlBuilder(q.textLength() + moreText, q.argCount() + moreArgs);
  }

  /// How many values a limit and an offset bind.
  private static int limitArgs(int limit, long offset) {
    return (limit >= 0 ? 1 : 0) + (offset >= 0 ? 1 : 0);
  }

  /// ` from t joins where … group by … having …`; `afterKey`, when given, adds `and key > ?`
  /// to the wheres.
  private void from(SqlBuilder out, Query q, @Nullable String afterKey, @Nullable Object after) {
    SqlBuilder sub = q.fromSub();
    if (sub != null) {
      out.append(" from (").append(sub).append(") as ").append(wrap(q.table()));
    } else {
      table(out.append(" from "), q.tableName());
    }
    if (!q.joins().isEmpty()) {
      out.append(q.joins());
    }
    boolean wheres = !q.wheres().isEmpty();
    if (afterKey != null) {
      out.append(" where ");
      if (wheres) {
        out.append('(').append(q.wheres()).append(") and ");
      }
      out.append(afterKey).append(" > ").value(after);
    } else if (wheres) {
      out.append(" where ").append(q.wheres());
    }
    if (!q.groups().isEmpty()) {
      out.append(" group by ").append(q.groups());
    }
    if (!q.havings().isEmpty()) {
      out.append(" having ").append(q.havings());
    }
  }

  private static void orders(SqlBuilder out, Query q) {
    if (!q.orders().isEmpty()) {
      out.append(" order by ").append(q.orders());
    }
  }

  /// Limit and offset, both bound. SQLite and MySQL need a limit before an offset, so an
  /// offset alone gets "no limit" (`-1` on SQLite, the largest unsigned bigint on MySQL).
  private void limitOffset(SqlBuilder out, int limit, long offset) {
    if (limit >= 0) {
      out.append(" limit ").value(limit);
    } else if (offset >= 0) {
      switch (dialect) {
        case SQLITE -> out.append(" limit -1");
        case MYSQL, MARIADB -> out.append(" limit 18446744073709551615");
        case POSTGRES -> { }
      }
    }
    if (offset > Integer.MAX_VALUE) {
      out.append(" offset ").value(offset);
    } else if (offset >= 0) {
      out.append(" offset ").value((int) offset);
    }
  }

  // ---- Writes ----------------------------------------------------------------------------

  /// `insert into t (a, b) values (?, ?), (?, ?)`; with `ignore`, rows that break a unique
  /// key are skipped (`insert or ignore` on SQLite, `insert ignore` on MySQL and MariaDB,
  /// `on conflict do nothing` on PostgreSQL).
  SqlBuilder insert(Query q, List<Values> rows, boolean ignore) {
    SqlBuilder out = new SqlBuilder();
    if (ignore && dialect == Dialect.SQLITE) {
      out.append("insert or ignore into ");
    } else if (ignore && mysql) {
      out.append("insert ignore into ");
    } else {
      out.append("insert into ");
    }
    out.append(wrap(q.table()));
    Values first = rows.getFirst();
    if (first.isEmpty()) {
      if (rows.size() != 1) {
        throw new IllegalArgumentException("only one row without columns can be inserted at once");
      }
      out.append(mysql ? " () values ()" : " default values");
    } else {
      columnList(out, first);
      out.append(" values ");
      for (int r = 0; r < rows.size(); r++) {
        out.append(r == 0 ? "(" : ", (");
        rowValues(out, first, rows.get(r));
        out.append(')');
      }
    }
    if (ignore && dialect == Dialect.POSTGRES) {
      out.append(" on conflict do nothing");
    }
    return out;
  }

  /// An insert that reads back the new `id`: PostgreSQL has no last-insert id, so it says
  /// `returning "id"`; the others report it with the update count.
  SqlBuilder insertGetId(Query q, Values row) {
    SqlBuilder out = insert(q, List.of(row), false);
    if (dialect == Dialect.POSTGRES) {
      out.append(" returning ").append(wrap("id"));
    }
    return out;
  }

  /// An insert that updates `update` columns of rows whose `unique` columns already exist:
  /// `on conflict (…) do update set c = excluded.c` on PostgreSQL and SQLite, `on duplicate
  /// key update c = values(c)` on MySQL and MariaDB (which use the table's unique keys and
  /// ignore `unique`).
  SqlBuilder upsert(Query q, List<Values> rows, List<String> unique, List<String> update) {
    SqlBuilder out = insert(q, rows, false);
    if (mysql) {
      out.append(" on duplicate key update ");
      for (int i = 0; i < update.size(); i++) {
        String c = wrap(update.get(i));
        out.append(i == 0 ? "" : ", ").append(c).append(" = values(").append(c).append(')');
      }
      return out;
    }
    out.append(" on conflict (");
    for (int i = 0; i < unique.size(); i++) {
      out.append(i == 0 ? "" : ", ").append(wrap(unique.get(i)));
    }
    out.append(") do update set ");
    String excluded = wrap("excluded") + ".";
    for (int i = 0; i < update.size(); i++) {
      String c = wrap(update.get(i));
      out.append(i == 0 ? "" : ", ").append(c).append(" = ").append(excluded).append(c);
    }
    return out;
  }

  private void columnList(SqlBuilder out, Values row) {
    out.append(" (");
    for (int i = 0; i < row.size(); i++) {
      out.append(i == 0 ? "" : ", ").append(wrap(row.column(i)));
    }
    out.append(')');
  }

  /// `row`'s values in the order of `first`'s columns.
  private static void rowValues(SqlBuilder out, Values first, Values row) {
    if (row.size() != first.size()) {
      throw sameColumns();
    }
    for (int i = 0; i < first.size(); i++) {
      String column = first.column(i);
      Object value;
      if (row.column(i).equals(column)) {
        value = row.value(i);
      } else if (row.has(column)) {
        value = row.get(column);
      } else {
        throw sameColumns();
      }
      if (i > 0) {
        out.append(", ");
      }
      out.value(value);
    }
  }

  private static IllegalArgumentException sameColumns() {
    return new IllegalArgumentException("every row of an insert must have the same columns");
  }

  /// `update t set a = ?, b = <raw> where …`.
  SqlBuilder update(Query q, Values values) {
    if (values.isEmpty()) {
      throw new IllegalArgumentException("update needs at least one column");
    }
    checkSingleTable(q, "update");
    SqlBuilder out = statement(q, values.size(), 16 * values.size());
    table(out.append("update "), q.tableName()).append(" set ");
    for (int i = 0; i < values.size(); i++) {
      name(i == 0 ? out : out.append(", "), values.column(i)).append(" = ");
      out.value(values.value(i));
    }
    whereOnly(out, q);
    return out;
  }

  /// `delete from t where …`.
  SqlBuilder delete(Query q) {
    checkSingleTable(q, "delete");
    SqlBuilder out = statement(q, 0);
    table(out.append("delete from "), q.tableName());
    whereOnly(out, q);
    return out;
  }

  private static void whereOnly(SqlBuilder out, Query q) {
    if (!q.wheres().isEmpty()) {
      out.append(" where ").append(q.wheres());
    }
  }

  /// Joins, limits and offsets on updates and deletes differ by database and are not
  /// supported; refusing them is safer than silently changing every matching row.
  private static void checkSingleTable(Query q, String statement) {
    if (!q.joins().isEmpty() || q.limitValue() >= 0 || q.offsetValue() >= 0) {
      throw new IllegalStateException(
          statement + " does not support joins, limit or offset in the query builder");
    }
  }

  /// Empties the table and restarts its ids. On SQLite, which has no `truncate`, this is the
  /// `delete`; the query also clears the table's `sqlite_sequence` row.
  String truncate(Query q) {
    String table = wrap(q.table());
    return switch (dialect) {
      case POSTGRES -> "truncate table " + table + " restart identity cascade";
      case MYSQL, MARIADB -> "truncate table " + table;
      case SQLITE -> "delete from " + table;
    };
  }
}
