package io.belac.larajava.database;

import io.belac.larajava.database.model.ModelMeta;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Types;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// A view of a JDBC result set's current row. One per query, moved along by the cursor.
///
/// Column labels are read from the driver only when something asks for them, and each only
/// once: on SQLite every label is a native call and three objects, so a mapper that reads by
/// position (a scalar, or a model whose select list is known, see [#nameModelColumns]) reads
/// none.
///
/// The primitive reads use the driver's primitive getters (no boxing) for columns that hold an
/// integer, a floating-point number or a boolean; any other column goes through the general
/// conversion. Each column is classified on its first primitive read: from the result's
/// metadata, or on SQLite (whose metadata reads the declared type with a regular expression)
/// from the class of the first non-null value read, which is what the column holds in a table
/// that keeps to its declared types.
final class JdbcRow extends Row {

  private static final byte UNKNOWN = 0;
  private static final byte OTHER = 1;
  private static final byte INTEGRAL = 2;
  private static final byte FLOATING = 3;
  private static final byte BOOLEAN = 4;

  private final ResultSet rs;
  private final String sql;
  private final Dialect dialect;
  private final int count;
  /// The model columns the result starts with, when [#nameModelColumns] recognised them.
  private @Nullable List<String> modelColumns;
  /// Labels read so far; null until the first is asked for.
  private String @Nullable [] names;
  /// JDBC types, to read dates and times as `java.time` values. Null on SQLite, which stores
  /// them as text.
  private final int @Nullable [] types;
  /// Each column's class for primitive reads ([#INTEGRAL], …), set on its first such read.
  private byte @Nullable [] classes;

  JdbcRow(ResultSet rs, String sql, Dialect dialect) throws SQLException {
    this.rs = rs;
    this.sql = sql;
    this.dialect = dialect;
    ResultSetMetaData md = rs.getMetaData();
    int n = md.getColumnCount();
    this.count = n;
    if (dialect == Dialect.SQLITE) {
      this.types = null;
    } else {
      int[] t = new int[n];
      for (int i = 0; i < n; i++) {
        t[i] = md.getColumnType(i + 1);
      }
      this.types = t;
    }
  }

  /// The statement this row belongs to.
  String sql() {
    return sql;
  }

  /// Names the first columns after `meta`'s columns, without asking the driver, when the
  /// statement starts with that model's own select list: then those columns are, in order,
  /// exactly the model's (see [ModelSelect]). The model's mapper finds them by name.
  void nameModelColumns(ModelMeta<?> meta) {
    List<String> columns = meta.columns();
    if (columns.size() <= count && ModelSelect.startsWithColumns(sql, dialect, meta)) {
      modelColumns = columns;
    }
  }

  @Override
  public int columnCount() {
    return count;
  }

  @Override
  public String columnName(int index) {
    List<String> model = modelColumns;
    if (model != null && index >= 0 && index < model.size()) {
      return model.get(index);
    }
    String[] n = labels();
    String name = n[index];
    if (name == null) {
      try {
        name = rs.getMetaData().getColumnLabel(index + 1);
      } catch (SQLException e) {
        throw QueryException.of(sql, e, dialect);
      }
      n[index] = name;
    }
    return name;
  }

  private String[] labels() {
    String[] n = names;
    if (n == null) {
      n = new String[count];
      names = n;
    }
    return n;
  }

  @Override
  public Row detach() {
    String[] labels = new String[count];
    @Nullable Object[] values = new Object[count];
    for (int i = 0; i < count; i++) {
      labels[i] = columnName(i);
      values[i] = raw(i);
    }
    return new DetachedRow(labels, values);
  }

  @Override
  protected long readLong(int index) {
    if (classOf(index) != INTEGRAL) {
      return super.readLong(index);
    }
    try {
      long v = rs.getLong(index + 1);
      if (v == 0 && rs.wasNull()) {
        throw nullColumn(index);
      }
      return v;
    } catch (SQLException e) {
      throw QueryException.of(sql, e, dialect);
    }
  }

  @Override
  protected @Nullable Long readLongOrNull(int index) {
    if (classOf(index) != INTEGRAL) {
      return super.readLongOrNull(index);
    }
    try {
      long v = rs.getLong(index + 1);
      return v == 0 && rs.wasNull() ? null : v;
    } catch (SQLException e) {
      throw QueryException.of(sql, e, dialect);
    }
  }

  @Override
  protected double readDouble(int index) {
    byte c = classOf(index);
    if (c != INTEGRAL && c != FLOATING) {
      return super.readDouble(index);
    }
    try {
      double v = rs.getDouble(index + 1);
      if (v == 0 && rs.wasNull()) {
        throw nullColumn(index);
      }
      return v;
    } catch (SQLException e) {
      throw QueryException.of(sql, e, dialect);
    }
  }

  @Override
  protected @Nullable Double readDoubleOrNull(int index) {
    byte c = classOf(index);
    if (c != INTEGRAL && c != FLOATING) {
      return super.readDoubleOrNull(index);
    }
    try {
      double v = rs.getDouble(index + 1);
      return v == 0 && rs.wasNull() ? null : v;
    } catch (SQLException e) {
      throw QueryException.of(sql, e, dialect);
    }
  }

  @Override
  protected boolean readBool(int index) {
    byte c = classOf(index);
    if (c != INTEGRAL && c != BOOLEAN) {
      return super.readBool(index);
    }
    try {
      boolean v = c == BOOLEAN ? rs.getBoolean(index + 1) : rs.getLong(index + 1) != 0;
      if (!v && rs.wasNull()) {
        throw nullColumn(index);
      }
      return v;
    } catch (SQLException e) {
      throw QueryException.of(sql, e, dialect);
    }
  }

  @Override
  protected @Nullable Boolean readBoolOrNull(int index) {
    byte c = classOf(index);
    if (c != INTEGRAL && c != BOOLEAN) {
      return super.readBoolOrNull(index);
    }
    try {
      boolean v = c == BOOLEAN ? rs.getBoolean(index + 1) : rs.getLong(index + 1) != 0;
      return !v && rs.wasNull() ? null : v;
    } catch (SQLException e) {
      throw QueryException.of(sql, e, dialect);
    }
  }

  private byte classOf(int index) {
    byte[] c = classes;
    if (c == null) {
      c = new byte[count];
      classes = c;
    }
    byte k = c[index];
    if (k == UNKNOWN) {
      k = classify(index);
      c[index] = k;
    }
    return k;
  }

  /// The class of a column; [#UNKNOWN] (read as [#OTHER] this time) for a SQLite column whose
  /// value here is `NULL`, which says nothing about the column.
  private byte classify(int index) {
    int[] t = types;
    if (t != null) {
      return switch (t[index]) {
        case Types.BIGINT, Types.INTEGER, Types.SMALLINT, Types.TINYINT -> INTEGRAL;
        case Types.DOUBLE, Types.FLOAT, Types.REAL -> FLOATING;
        case Types.BOOLEAN, Types.BIT -> BOOLEAN;
        default -> OTHER;
      };
    }
    try {
      return switch (rs.getObject(index + 1)) {
        case null -> UNKNOWN;
        case Integer v -> INTEGRAL;
        case Long v -> INTEGRAL;
        case Double v -> FLOATING;
        default -> OTHER;
      };
    } catch (SQLException e) {
      throw QueryException.of(sql, e, dialect);
    }
  }

  @Override
  protected @Nullable Object raw(int index) {
    int c = index + 1;
    try {
      int[] t = types;
      if (t == null) {
        return rs.getObject(c);
      }
      return switch (t[index]) {
        case Types.TIMESTAMP -> rs.getObject(c, LocalDateTime.class);
        case Types.TIMESTAMP_WITH_TIMEZONE -> rs.getObject(c, OffsetDateTime.class);
        case Types.DATE -> rs.getObject(c, LocalDate.class);
        case Types.TIME -> rs.getObject(c, LocalTime.class);
        default -> rs.getObject(c);
      };
    } catch (SQLException e) {
      throw QueryException.of(sql, e, dialect);
    }
  }
}
