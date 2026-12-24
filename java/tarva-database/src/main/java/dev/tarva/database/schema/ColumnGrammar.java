package dev.tarva.database.schema;

import dev.tarva.database.Dialect;
import dev.tarva.database.Identifiers;
import dev.tarva.database.Raw;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/// The SQL of one column: its type for a dialect, then nullability, default and comment.
final class ColumnGrammar {

  private final Dialect dialect;
  private final boolean postgres;
  private final boolean mysql;

  ColumnGrammar(Dialect dialect) {
    this.dialect = dialect;
    this.postgres = dialect == Dialect.POSTGRES;
    this.mysql = dialect == Dialect.MYSQL || dialect == Dialect.MARIADB;
  }

  /// The column as it appears in `create table` or `add column`.
  String definition(ColumnDefinition c) {
    StringBuilder sql = new StringBuilder(Identifiers.quote(dialect, c.name()));
    sql.append(' ').append(type(c));
    if (c.kind().autoIncrement()) {
      return sql.toString();
    }
    if (mysql && c.kind().numeric() && (c.isUnsigned() || c.kind() == ColumnKind.FOREIGN_ID)) {
      sql.append(" unsigned");
    }
    if (c.generatedExpression() != null) {
      sql.append(" generated always as (")
          .append(c.generatedExpression())
          .append(c.isGeneratedStored() ? ") stored" : ") virtual");
      return sql.toString();
    }
    sql.append(c.isNullable() ? " null" : " not null");
    if (c.usesCurrent()) {
      sql.append(" default ").append(mysql && c.kind().dateTime() ? "current_timestamp(6)"
          : "current_timestamp");
    } else if (c.hasDefault()) {
      Object value = c.defaultValue();
      String literal = SqlLiteral.of(dialect, Objects.requireNonNull(value));
      sql.append(" default ").append(value instanceof Raw && dialect == Dialect.SQLITE
          ? "(" + literal + ")" : literal);
    }
    String comment = c.comment();
    if (mysql && comment != null) {
      sql.append(" comment ").append(SqlLiteral.string(dialect, comment));
    }
    return sql.toString();
  }

  /// The type, including `primary key` for a key that numbers itself and the `check` of an
  /// enumeration where the database has no native one.
  String type(ColumnDefinition c) {
    return switch (c.kind()) {
      case INCREMENTS -> pick("serial primary key", "int unsigned auto_increment primary key",
          "integer primary key autoincrement");
      case BIG_INCREMENTS -> pick("bigserial primary key",
          "bigint unsigned auto_increment primary key", "integer primary key autoincrement");
      case INTEGER -> pick("integer", "int", "integer");
      case BIG_INTEGER, FOREIGN_ID -> pick("bigint", "bigint", "integer");
      case SMALL_INTEGER -> pick("smallint", "smallint", "integer");
      case TINY_INTEGER -> pick("smallint", "tinyint", "integer");
      case FLOAT -> pick("real", "float", "float");
      case DOUBLE -> pick("double precision", "double", "double");
      case DECIMAL -> dialect == Dialect.SQLITE ? "numeric"
          : "decimal(" + c.total() + "," + c.places() + ")";
      case BOOLEAN -> pick("boolean", "tinyint(1)", "integer");
      case STRING -> "varchar(" + c.length() + ")";
      case CHAR -> "char(" + c.length() + ")";
      case TEXT -> "text";
      case MEDIUM_TEXT -> pick("text", "mediumtext", "text");
      case LONG_TEXT -> pick("text", "longtext", "text");
      case ENUM -> enumeration(c);
      case JSON -> pick("json", "json", "text");
      case JSONB -> pick("jsonb", "json", "text");
      case DATE -> "date";
      case TIME -> "time";
      case DATE_TIME -> pick("timestamp", "datetime(6)", "datetime");
      case TIMESTAMP -> pick("timestamp", "datetime(6)", "datetime");
      case BINARY -> pick("bytea", "longblob", "blob"); // MySQL's blob holds 64 KB
      case UUID -> pick("uuid", "char(36)", "char(36)");
      case ULID -> "char(26)";
      case VECTOR -> pick("vector(" + c.vectorDimensions() + ")", "json", "text");
    };
  }

  private String enumeration(ColumnDefinition c) {
    String list = c.values().stream()
        .map(v -> SqlLiteral.string(dialect, v))
        .collect(Collectors.joining(", "));
    if (mysql) {
      return "enum(" + list + ")";
    }
    String base = postgres ? "varchar(255)" : "text";
    return base + " check (" + Identifiers.quote(dialect, c.name()) + " in (" + list + "))";
  }

  /// `comment on column` statements, for PostgreSQL, which has no inline comments.
  List<String> comments(String table, List<ColumnDefinition> columns) {
    if (!postgres) {
      return List.of();
    }
    return columns.stream()
        .filter(c -> c.comment() != null)
        .map(c -> "comment on column " + Identifiers.quote(dialect, table) + "."
            + Identifiers.quote(dialect, c.name()) + " is "
            + SqlLiteral.string(dialect, String.valueOf(c.comment())))
        .toList();
  }

  private String pick(String pg, String my, String sqlite) {
    return postgres ? pg : mysql ? my : sqlite;
  }
}
