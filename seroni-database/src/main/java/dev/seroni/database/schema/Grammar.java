package dev.seroni.database.schema;

import dev.seroni.database.Dialect;
import dev.seroni.database.Identifiers;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/// Turns a [Blueprint] and the table operations into DDL for one dialect. Every statement is
/// a plain string with no placeholders; names are validated and quoted, literals escaped.
final class Grammar {

  private final Dialect dialect;
  private final ColumnGrammar columns;
  private final boolean sqlite;
  private final boolean mysql;

  Grammar(Dialect dialect) {
    this.dialect = dialect;
    this.columns = new ColumnGrammar(dialect);
    this.sqlite = dialect == Dialect.SQLITE;
    this.mysql = dialect == Dialect.MYSQL || dialect == Dialect.MARIADB;
  }

  /// `create table`, with the primary key and foreign keys inline, then one statement for each
  /// index and comment.
  List<String> create(Blueprint t) {
    List<IndexDefinition> indexes = t.indexes();
    List<String> parts = new ArrayList<>();
    for (ColumnDefinition c : t.columns()) {
      parts.add(columns.definition(c));
    }
    for (IndexDefinition i : indexes) {
      if (i.kind() == IndexKind.PRIMARY) {
        parts.add("constraint " + q(i.nameFor(t.table())) + " primary key (" + list(i.columns())
            + ")");
      }
    }
    for (ForeignKeyDefinition fk : t.foreignKeys()) {
      parts.add("constraint " + q(fk.nameFor(t.table())) + " " + foreignKey(fk));
    }
    for (CheckConstraint check : t.checks()) {
      if (check.name() != null) {
        parts.add("constraint " + q(check.name()) + " check (" + check.expression() + ")");
      } else {
        parts.add("check (" + check.expression() + ")");
      }
    }
    List<String> out = new ArrayList<>();
    out.add("create table " + q(t.table()) + " (" + String.join(", ", parts) + ")");
    addIndexes(out, t, indexes);
    out.addAll(columns.comments(t.table(), t.columns()));
    return out;
  }

  /// Added columns, then renames and drops in the order given, then new indexes and keys.
  List<String> alter(Blueprint t) {
    String alter = "alter table " + q(t.table());
    List<String> out = new ArrayList<>();
    for (ColumnDefinition c : t.columns()) {
      if (c.isChange()) {
        addChangeColumn(out, alter, c);
      } else {
        out.add(alter + " add column " + columns.definition(c));
      }
    }
    out.addAll(columns.comments(t.table(), t.columns()));
    for (Alteration a : t.alterations()) {
      out.add(alteration(alter, a));
    }
    List<IndexDefinition> indexes = t.indexes();
    for (IndexDefinition i : indexes) {
      if (i.kind() == IndexKind.PRIMARY) {
        if (sqlite) {
          throw unsupported("adding a primary key to the existing table " + t.table());
        }
        out.add(alter + " add constraint " + q(i.nameFor(t.table())) + " primary key ("
            + list(i.columns()) + ")");
      }
    }
    addIndexes(out, t, indexes);
    for (ForeignKeyDefinition fk : t.foreignKeys()) {
      if (sqlite) {
        throw unsupported("adding a foreign key to the existing table " + t.table()
            + ". SQLite needs the table rebuilt for that; declare the foreign key when creating"
            + " the table");
      }
      out.add(alter + " add constraint " + q(fk.nameFor(t.table())) + " " + foreignKey(fk));
    }
    return out;
  }

  String rename(String from, String to) {
    return mysql ? "rename table " + q(from) + " to " + q(to)
        : "alter table " + q(from) + " rename to " + q(to);
  }

  String drop(String table) {
    return "drop table " + q(table);
  }

  String dropIfExists(String table) {
    return "drop table if exists " + q(table);
  }

  String createView(String name, String selectSql) {
    return "create view " + q(Identifiers.check(name)) + " as " + selectSql;
  }

  String dropView(String name) {
    return "drop view " + q(Identifiers.check(name));
  }

  String dropViewIfExists(String name) {
    return "drop view if exists " + q(Identifiers.check(name));
  }

  String disableForeignKeyChecks() {
    if (sqlite) {
      return "pragma foreign_keys = off";
    }
    if (mysql) {
      return "set foreign_key_checks = 0";
    }
    return "set session_replication_role = 'replica'";
  }

  String enableForeignKeyChecks() {
    if (sqlite) {
      return "pragma foreign_keys = on";
    }
    if (mysql) {
      return "set foreign_key_checks = 1";
    }
    return "set session_replication_role = 'origin'";
  }

  private void addChangeColumn(List<String> out, String alter, ColumnDefinition c) {
    if (mysql) {
      out.add(alter + " modify column " + columns.definition(c));
      return;
    }
    if (dialect == Dialect.POSTGRES) {
      String col = q(c.name());
      out.add(alter + " alter column " + col + " type " + columns.type(c));
      out.add(
          alter
              + " alter column "
              + col
              + (c.isNullable() ? " drop not null" : " set not null"));
      return;
    }
    throw unsupported("changing column " + c.name() + " directly");
  }

  /// Statements that drop every table in `tables`, whatever points at what. PostgreSQL drops
  /// with `cascade`; SQLite defers foreign key checks to the end of the transaction they run
  /// in; MySQL and MariaDB turn the checks off (see [#restoreChecks()]).
  List<String> dropAll(List<String> tables) {
    List<String> out = new ArrayList<>();
    if (sqlite) {
      out.add("pragma defer_foreign_keys = on");
    } else if (mysql) {
      out.add("set foreign_key_checks = 0");
    }
    for (String table : tables) {
      out.add(dropIfExists(table) + (dialect == Dialect.POSTGRES ? " cascade" : ""));
    }
    return out;
  }

  /// The statement to run after [#dropAll(List)], even when it failed; null when there is none.
  @Nullable String restoreChecks() {
    return mysql ? "set foreign_key_checks = 1" : null;
  }

  // ---- Introspection ---------------------------------------------------------------------

  String hasTable() {
    return sqlite
        ? "select count(*) from sqlite_master where type = 'table' and name = ?"
        : "select count(*) from information_schema.tables where table_schema = " + schema()
            + " and table_name = ?";
  }

  String tables() {
    return sqlite
        ? "select name from sqlite_master where type = 'table' and name not like 'sqlite!_%'"
            + " escape '!' order by name"
        : "select table_name as name from information_schema.tables where table_schema = "
            + schema() + " and table_type = 'BASE TABLE' order by table_name";
  }

  String columns() {
    return sqlite
        ? "select name, type, \"notnull\" as not_null, pk from pragma_table_info(?)"
        : "select column_name as name, data_type as type, is_nullable as nullable"
            + " from information_schema.columns where table_schema = " + schema()
            + " and table_name = ? order by ordinal_position";
  }

  private String schema() {
    return mysql ? "database()" : "current_schema()";
  }

  // ---- Pieces ----------------------------------------------------------------------------

  private void addIndexes(List<String> out, Blueprint t, List<IndexDefinition> indexes) {
    for (IndexDefinition i : indexes) {
      if (i.kind() == IndexKind.FULLTEXT) {
        if (dialect == Dialect.POSTGRES) {
          String concat =
              i.columns().stream()
                  .map(c -> "coalesce(" + q(c) + ", '')")
                  .collect(Collectors.joining(" || ' ' || "));
          out.add(
              "create index "
                  + q(i.nameFor(t.table()))
                  + " on "
                  + q(t.table())
                  + " using gin (to_tsvector('english', "
                  + concat
                  + "))");
        } else if (mysql) {
          out.add(
              "create fulltext index "
                  + q(i.nameFor(t.table()))
                  + " on "
                  + q(t.table())
                  + " ("
                  + list(i.columns())
                  + ")");
        } else {
          out.add(
              "create index "
                  + q(i.nameFor(t.table()))
                  + " on "
                  + q(t.table())
                  + " ("
                  + list(i.columns())
                  + ")");
        }
      } else if (i.kind() != IndexKind.PRIMARY) {
        out.add("create " + (i.kind() == IndexKind.UNIQUE ? "unique " : "") + "index "
            + q(i.nameFor(t.table())) + " on " + q(t.table()) + " (" + list(i.columns()) + ")");
      }
    }
  }

  private String foreignKey(ForeignKeyDefinition fk) {
    StringBuilder sql = new StringBuilder("foreign key (").append(list(fk.columns()))
        .append(") references ").append(q(fk.referencedTable())).append(" (")
        .append(list(fk.referencedColumns())).append(')');
    ForeignAction onDelete = fk.onDelete();
    if (onDelete != null) {
      sql.append(" on delete ").append(onDelete.sql());
    }
    ForeignAction onUpdate = fk.onUpdate();
    if (onUpdate != null) {
      sql.append(" on update ").append(onUpdate.sql());
    }
    return sql.toString();
  }

  private String alteration(String alter, Alteration a) {
    return switch (a.kind()) {
      case RENAME_COLUMN -> alter + " rename column " + q(a.name()) + " to "
          + q(String.valueOf(a.to()));
      case DROP_COLUMN -> alter + " drop column " + q(a.name());
      case DROP_INDEX, DROP_UNIQUE -> mysql ? alter + " drop index " + q(a.name())
          : "drop index " + q(a.name());
      case DROP_FOREIGN -> {
        if (sqlite) {
          throw unsupported("dropping foreign key " + a.name() + " from an existing table");
        }
        yield alter + (mysql ? " drop foreign key " : " drop constraint ") + q(a.name());
      }
    };
  }

  private static UnsupportedOperationException unsupported(String what) {
    return new UnsupportedOperationException("SQLite does not support " + what);
  }

  private String q(String name) {
    return Identifiers.quote(dialect, name);
  }

  private String list(List<String> names) {
    return names.stream().map(this::q).collect(Collectors.joining(", "));
  }
}
