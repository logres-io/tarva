package io.belac.larajava.database.schema;

import io.belac.larajava.database.Database;
import io.belac.larajava.database.Dialect;
import io.belac.larajava.database.Row;
import io.belac.larajava.database.RowMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;

/// The schema builder on one [Database]. [Schema] is the same calls on the bound database.
///
/// Every statement is built before any runs, so a bad name or a bad definition changes nothing.
/// The statements of one call run in one transaction, which PostgreSQL and SQLite honour for
/// DDL. MySQL and MariaDB commit each DDL statement as it runs.
public final class SchemaManager {

  private final Database db;
  private final Grammar grammar;

  public SchemaManager(Database db) {
    this.db = db;
    this.grammar = new Grammar(db.dialect());
  }

  /// Creates a table. Columns are `NOT NULL` unless `nullable()`.
  public void create(String table, Consumer<Blueprint> definition) {
    Blueprint blueprint = new Blueprint(table);
    definition.accept(blueprint);
    run(grammar.create(blueprint));
  }

  /// Changes a table: add columns, indexes and foreign keys, rename or drop columns, drop
  /// indexes and foreign keys. On SQLite, adding a foreign key to an existing table throws
  /// [UnsupportedOperationException].
  public void alter(String table, Consumer<Blueprint> definition) {
    Blueprint blueprint = new Blueprint(table);
    definition.accept(blueprint);
    run(grammar.alter(blueprint));
  }

  public void rename(String from, String to) {
    run(List.of(grammar.rename(from, to)));
  }

  /// Drops a table; fails with a `QueryException` when there is none.
  public void drop(String table) {
    run(List.of(grammar.drop(table)));
  }

  public void dropIfExists(String table) {
    run(List.of(grammar.dropIfExists(table)));
  }

  /// Drops every table, in any foreign key order.
  public void dropAllTables() {
    List<String> tables = tables();
    if (tables.isEmpty()) {
      return;
    }
    List<String> statements = grammar.dropAll(tables);
    @Nullable String restore = grammar.restoreChecks();
    try {
      db.transaction(() -> {
        try {
          statements.forEach(db::unprepared);
        } finally {
          if (restore != null) {
            db.unprepared(restore);
          }
        }
      });
    } catch (RuntimeException e) {
      throw e;
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  public boolean hasTable(String table) {
    return db.selectOne(Long.class, grammar.hasTable(), table) > 0;
  }

  /// Whether the table has the column; names compare without regard to case.
  public boolean hasColumn(String table, String column) {
    return hasColumns(table, column);
  }

  public boolean hasColumns(String table, String... columns) {
    List<ColumnInfo> existing = columns(table);
    for (String wanted : columns) {
      if (existing.stream().noneMatch(c -> c.name().equalsIgnoreCase(wanted))) {
        return false;
      }
    }
    return true;
  }

  /// The names of all tables, in order; on SQLite without its own `sqlite_` tables.
  public List<String> tables() {
    return db.select(String.class, grammar.tables());
  }

  /// The columns of a table in order; empty when there is no such table.
  public List<ColumnInfo> columns(String table) {
    RowMapper<ColumnInfo> mapper =
        db.dialect() == Dialect.SQLITE ? SchemaManager::sqliteColumn : SchemaManager::column;
    return db.select(mapper, grammar.columns(), table);
  }

  private static ColumnInfo sqliteColumn(Row row) {
    boolean nullable = row.intValue("not_null") == 0 && row.intValue("pk") == 0;
    return new ColumnInfo(
        row.string("name"), row.string("type").toLowerCase(Locale.ROOT), nullable);
  }

  private static ColumnInfo column(Row row) {
    return new ColumnInfo(
        row.string("name"), row.string("type"), "YES".equals(row.string("nullable")));
  }

  private void run(List<String> statements) {
    if (statements.size() == 1) {
      db.unprepared(statements.get(0));
      return;
    }
    List<String> all = new ArrayList<>(statements);
    try {
      db.transaction(() -> all.forEach(db::unprepared));
    } catch (RuntimeException e) {
      throw e;
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }
}
