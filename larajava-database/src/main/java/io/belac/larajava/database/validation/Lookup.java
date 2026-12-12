package io.belac.larajava.database.validation;

import io.belac.larajava.database.DB;
import io.belac.larajava.database.Dialect;
import io.belac.larajava.database.model.ModelMeta;
import io.belac.larajava.database.query.Query;
import io.belac.larajava.validation.FieldType;
import io.belac.larajava.validation.RuleContext;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.UUID;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/// The query behind `unique` and `exists`: does a row of `table` have the field's value in
/// `column`, apart from an ignored key and within extra conditions? Immutable; each `with…`
/// returns a copy. Runs one `exists` query, every value bound.
final class Lookup {

  /// The names the query builder accepts, checked here too for the one raw fragment
  /// (`lower(column)`).
  private static final Pattern NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

  private static final Object[] NO_WHERES = new Object[0];

  private final String table;
  /// The column to match; null means the field's own name.
  private final @Nullable String column;
  private final String keyColumn;
  private final @Nullable Object ignored;
  private final String ignoredColumn;
  /// Pairs of column and value.
  private final Object[] wheres;
  private final boolean ignoreCase;

  private Lookup(
      String table, @Nullable String column, String keyColumn, @Nullable Object ignored,
      String ignoredColumn, Object[] wheres, boolean ignoreCase) {
    this.table = table;
    this.column = column;
    this.keyColumn = keyColumn;
    this.ignored = ignored;
    this.ignoredColumn = ignoredColumn;
    this.wheres = wheres;
    this.ignoreCase = ignoreCase;
  }

  static Lookup of(String table, @Nullable String column, String keyColumn) {
    return new Lookup(table, column, keyColumn, null, keyColumn, NO_WHERES, false);
  }

  /// Leaves out the row whose `idColumn` is `idOrModel` (a key, or a model whose key is
  /// read).
  Lookup ignoring(Object idOrModel, String idColumn) {
    return new Lookup(table, column, keyColumn, keyOf(idOrModel), idColumn, wheres, ignoreCase);
  }

  Lookup ignoring(Object idOrModel) {
    return ignoring(idOrModel, keyColumn);
  }

  Lookup where(String whereColumn, @Nullable Object value) {
    Object[] more = Arrays.copyOf(wheres, wheres.length + 2);
    more[wheres.length] = whereColumn;
    more[wheres.length + 1] = value;
    return new Lookup(table, column, keyColumn, ignored, ignoredColumn, more, ignoreCase);
  }

  Lookup ignoringCase() {
    return new Lookup(table, column, keyColumn, ignored, ignoredColumn, wheres, true);
  }

  /// Whether a matching row exists. Returns false when the value is not a scalar.
  boolean matches(RuleContext ctx) {
    String text = ctx.text();
    if (text == null) {
      return false;
    }
    String col = column != null ? column : fieldName(ctx.attribute());
    Object value = typed(ctx.type(), text);
    Query query = DB.table(table);
    if (ignoreCase) {
      if (!NAME.matcher(col).matches()) {
        throw new IllegalArgumentException("not a column name: '" + col + "'");
      }
      query.whereRaw("lower(" + quote(col) + ") = lower(?)", value);
    } else {
      query.whereEq(col, value);
    }
    if (ignored != null) {
      query.whereNe(ignoredColumn, ignored);
    }
    for (int i = 0; i < wheres.length; i += 2) {
      String c = (String) wheres[i];
      Object v = wheres[i + 1];
      if (v == null) {
        query.whereNull(c);
      } else {
        query.whereEq(c, v);
      }
    }
    return query.exists();
  }

  /// The last name in a key that is not a list index: `email` for `author.email`, `tags` for
  /// `tags.0`.
  static String fieldName(String key) {
    int end = key.length();
    while (true) {
      int dot = key.lastIndexOf('.', end - 1);
      String segment = key.substring(dot + 1, end);
      if (dot < 0 || !isDigits(segment)) {
        return segment;
      }
      end = dot;
    }
  }

  /// The value bound as the column's likely type, so strict databases compare like with like.
  private static Object typed(FieldType type, String text) {
    try {
      if (type == FieldType.INTEGER) {
        return Long.parseLong(text);
      } else if (type == FieldType.NUMBER) {
        return new BigDecimal(text);
      } else if (type == FieldType.UUID) {
        return UUID.fromString(text);
      }
      return text;
    } catch (IllegalArgumentException e) {
      return text;
    }
  }

  private static String quote(String name) {
    Dialect dialect = DB.connection().dialect();
    return dialect == Dialect.MYSQL || dialect == Dialect.MARIADB
        ? "`" + name + "`"
        : "\"" + name + "\"";
  }

  /// A model's key, or the value itself.
  private static @Nullable Object keyOf(Object idOrModel) {
    if (idOrModel instanceof Record model) {
      @SuppressWarnings("unchecked")
      ModelMeta<Object> meta = (ModelMeta<Object>) (ModelMeta<?>) ModelMeta.of(model.getClass());
      return meta.key(model);
    }
    return idOrModel;
  }

  private static boolean isDigits(String s) {
    if (s.isEmpty()) {
      return false;
    }
    for (int i = 0; i < s.length(); i++) {
      if (s.charAt(i) < '0' || s.charAt(i) > '9') {
        return false;
      }
    }
    return true;
  }
}
