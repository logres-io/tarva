package io.belac.larajava.database.schema;

import io.belac.larajava.database.Dialect;
import io.belac.larajava.database.Raw;
import java.math.BigDecimal;
import java.math.BigInteger;

/// SQL literals for DDL, where values cannot be bound: default values, enum values, comments.
final class SqlLiteral {

  private SqlLiteral() {}

  /// Throws [IllegalArgumentException] unless `value` can be a default.
  static void check(Object value) {
    if (value instanceof Raw raw) {
      if (!raw.args().isEmpty()) {
        throw new IllegalArgumentException(
            "a raw default cannot take arguments, since DDL cannot bind them: " + raw);
      }
    } else if (value instanceof Double || value instanceof Float) {
      if (Double.isNaN(((Number) value).doubleValue())
          || Double.isInfinite(((Number) value).doubleValue())) {
        throw new IllegalArgumentException("a default must be a finite number, not " + value);
      }
    } else if (!(value instanceof String || value instanceof Boolean || value instanceof Integer
        || value instanceof Long || value instanceof Short || value instanceof Byte
        || value instanceof BigInteger || value instanceof BigDecimal)) {
      throw new IllegalArgumentException(
          "a default must be a string, number, boolean or DB.raw(...), not "
              + value.getClass().getName());
    }
  }

  /// A default value as SQL.
  static String of(Dialect dialect, Object value) {
    check(value);
    return switch (value) {
      case String s -> string(dialect, s);
      case Boolean b -> dialect == Dialect.POSTGRES ? String.valueOf(b) : b ? "1" : "0";
      case BigDecimal d -> d.toPlainString();
      case Raw raw -> raw.sql();
      default -> value.toString();
    };
  }

  /// A quoted string: `'` is doubled, and so is `\` on MySQL and MariaDB, where it escapes.
  static String string(Dialect dialect, String text) {
    boolean backslash = dialect == Dialect.MYSQL || dialect == Dialect.MARIADB;
    StringBuilder sb = new StringBuilder(text.length() + 2).append('\'');
    for (int i = 0; i < text.length(); i++) {
      char c = text.charAt(i);
      if (c == '\'' || (backslash && c == '\\')) {
        sb.append(c);
      }
      sb.append(c);
    }
    return sb.append('\'').toString();
  }
}
