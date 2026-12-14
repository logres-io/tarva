package dev.seroni.database.schema;

import dev.seroni.database.DB;
import dev.seroni.database.Database;
import java.util.List;
import java.util.function.Consumer;

/// Creates, changes and inspects tables on the bound database, like Laravel's `Schema::`.
///
/// ```java
/// Schema.create("posts", table -> {
///   table.id();
///   table.string("title");
///   table.timestamps();
/// });
/// Schema.alter("posts", table -> table.text("body").nullable());
/// ```
///
/// Table and column names must match `[A-Za-z_][A-Za-z0-9_]*`; anything else throws
/// `IllegalArgumentException` before any SQL runs. See [SchemaManager] for the details of each
/// call, and [Blueprint] for the column types.
public final class Schema {

  private Schema() {}

  /// The same calls on another database than the bound one.
  public static SchemaManager on(Database db) {
    return new SchemaManager(db);
  }

  public static void create(String table, Consumer<Blueprint> definition) {
    on(DB.connection()).create(table, definition);
  }

  public static void alter(String table, Consumer<Blueprint> definition) {
    on(DB.connection()).alter(table, definition);
  }

  public static void rename(String from, String to) {
    on(DB.connection()).rename(from, to);
  }

  /// Fails when the table does not exist; see [#dropIfExists(String)].
  public static void drop(String table) {
    on(DB.connection()).drop(table);
  }

  public static void dropIfExists(String table) {
    on(DB.connection()).dropIfExists(table);
  }

  public static void dropAllTables() {
    on(DB.connection()).dropAllTables();
  }

  public static boolean hasTable(String table) {
    return on(DB.connection()).hasTable(table);
  }

  public static boolean hasColumn(String table, String column) {
    return on(DB.connection()).hasColumn(table, column);
  }

  public static boolean hasColumns(String table, String... columns) {
    return on(DB.connection()).hasColumns(table, columns);
  }

  public static List<String> tables() {
    return on(DB.connection()).tables();
  }

  public static List<ColumnInfo> columns(String table) {
    return on(DB.connection()).columns(table);
  }

  public static void createView(String name, String selectSql) {
    on(DB.connection()).createView(name, selectSql);
  }

  public static void dropView(String name) {
    on(DB.connection()).dropView(name);
  }

  public static void dropViewIfExists(String name) {
    on(DB.connection()).dropViewIfExists(name);
  }

  public static void withoutForeignKeyConstraints(Runnable action) {
    on(DB.connection()).withoutForeignKeyConstraints(action);
  }

  public static String dumpSql() {
    return on(DB.connection()).dumpSql();
  }
}
