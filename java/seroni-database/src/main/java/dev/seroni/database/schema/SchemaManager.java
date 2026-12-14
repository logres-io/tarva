package dev.seroni.database.schema;

import dev.seroni.database.Database;
import dev.seroni.database.Dialect;
import dev.seroni.database.Identifiers;
import dev.seroni.database.Row;
import dev.seroni.database.RowMapper;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Collectors;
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
    if (db.dialect() == Dialect.SQLITE
        && blueprint.columns().stream().anyMatch(ColumnDefinition::isChange)) {
      rebuildSqliteTableForChanges(table, blueprint);
      return;
    }
    run(grammar.alter(blueprint));
  }

  public void createView(String name, String selectSql) {
    run(List.of(grammar.createView(name, selectSql)));
  }

  public void dropView(String name) {
    run(List.of(grammar.dropView(name)));
  }

  public void dropViewIfExists(String name) {
    run(List.of(grammar.dropViewIfExists(name)));
  }

  /// Runs `action` with foreign key constraints temporarily disabled on the active connection,
  /// restoring them in a `finally` block.
  public void withoutForeignKeyConstraints(Runnable action) {
    db.unprepared(grammar.disableForeignKeyChecks());
    try {
      action.run();
    } finally {
      db.unprepared(grammar.enableForeignKeyChecks());
    }
  }

  /// Exports the database's table, index, and view DDL as a SQL script (used by `schema:dump`).
  public String dumpSql() {
    StringBuilder out = new StringBuilder();
    if (db.dialect() == Dialect.SQLITE) {
      List<String> ddls =
          db.select(
              String.class,
              "select sql from sqlite_master where sql is not null and name not like 'sqlite!_%'"
                  + " escape '!' order by case type when 'table' then 0 when 'index' then 1 else 2 end, name");
      for (String sql : ddls) {
        out.append(sql).append(";\n");
      }
      return out.toString();
    }
    for (String table : tables()) {
      List<ColumnInfo> cols = columns(table);
      String q = String.valueOf(db.dialect().identifierQuote());
      String colDefs =
          cols.stream()
              .map(c -> q + c.name() + q + " " + c.type() + (c.nullable() ? " null" : " not null"))
              .collect(Collectors.joining(", "));
      out.append("create table ").append(q).append(table).append(q).append(" (").append(colDefs).append(");\n");
    }
    return out.toString();
  }

  private void rebuildSqliteTableForChanges(String table, Blueprint blueprint) {
    List<Row> existing =
        db.select(
            Row.class,
            "select name, type, \"notnull\" as not_null, pk, hidden from pragma_table_xinfo(?)",
            table);
    if (existing.isEmpty()) {
      throw new IllegalStateException("table '" + table + "' does not exist");
    }
    Map<String, ColumnDefinition> changes = new LinkedHashMap<>();
    List<ColumnDefinition> additions = new ArrayList<>();
    for (ColumnDefinition col : blueprint.columns()) {
      if (col.isChange()) {
        changes.put(col.name().toLowerCase(Locale.ROOT), col);
      } else {
        additions.add(col);
      }
    }
    ColumnGrammar colGrammar = new ColumnGrammar(Dialect.SQLITE);
    List<String> colDefs = new ArrayList<>();
    List<String> copyCols = new ArrayList<>();
    for (Row row : existing) {
      String name = row.string("name");
      String type = row.string("type");
      boolean notNull = row.intValue("not_null") != 0;
      boolean pk = row.intValue("pk") != 0;
      int hidden = row.intValue("hidden");
      if (hidden == 2 || hidden == 3) {
        // Generated columns are recomputed automatically; skip in copy list.
        continue;
      }
      ColumnDefinition changed = changes.get(name.toLowerCase(Locale.ROOT));
      String qName = Identifiers.quote(Dialect.SQLITE, name);
      copyCols.add(qName);
      if (changed != null) {
        colDefs.add(colGrammar.definition(changed));
      } else if (pk && "integer".equalsIgnoreCase(type)) {
        colDefs.add(qName + " integer primary key autoincrement");
      } else if (pk) {
        colDefs.add(qName + " " + type + " primary key");
      } else {
        colDefs.add(qName + " " + type + (notNull ? " not null" : " null"));
      }
    }
    for (ColumnDefinition add : additions) {
      colDefs.add(colGrammar.definition(add));
    }
    String tmp = "__seroni_rebuild_" + table;
    String qTable = Identifiers.quote(Dialect.SQLITE, table);
    String qTmp = Identifiers.quote(Dialect.SQLITE, tmp);
    String colList = String.join(", ", copyCols);
    withoutForeignKeyConstraints(
        () ->
            run(
                List.of(
                    "create table " + qTmp + " (" + String.join(", ", colDefs) + ")",
                    "insert into " + qTmp + " (" + colList + ") select " + colList + " from " + qTable,
                    "drop table " + qTable,
                    "alter table " + qTmp + " rename to " + qTable)));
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
