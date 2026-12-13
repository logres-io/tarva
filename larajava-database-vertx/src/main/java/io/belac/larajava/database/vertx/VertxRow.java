package io.belac.larajava.database.vertx;

import io.belac.larajava.database.Row;
import io.vertx.core.buffer.Buffer;
import io.vertx.sqlclient.data.Numeric;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// Reusable cursor-style [Row] adapter over a Vert.x [io.vertx.sqlclient.Row]. One instance is
/// allocated per query and moved across the `RowSet`, unwrapping Vert.x [Numeric] and [Buffer]
/// values so callers see the exact same Java types as JDBC.
final class VertxRow extends Row {

  private final List<String> columnNames;
  private final int count;
  /// Copied out of `columnNames` only when a row is detached; reading by position never needs it.
  private String @Nullable [] names;
  private io.vertx.sqlclient.Row current;

  VertxRow(List<String> columnNames, io.vertx.sqlclient.Row first) {
    this.columnNames = columnNames;
    this.count = columnNames.size();
    this.current = first;
  }

  void moveTo(io.vertx.sqlclient.Row row) {
    this.current = row;
  }

  @Override
  public int columnCount() {
    return count;
  }

  @Override
  public String columnName(int index) {
    return columnNames.get(index);
  }

  @Override
  public Row detach() {
    @Nullable Object[] values = new Object[count];
    for (int i = 0; i < count; i++) {
      values[i] = raw(i);
    }
    String[] copied = names;
    if (copied == null) {
      copied = columnNames.toArray(new String[0]);
      names = copied;
    }
    return Row.detached(copied, values);
  }

  @Override
  protected long readLong(int index) {
    Object v = current.getValue(index);
    if (v == null) {
      throw nullColumn(index);
    }
    if (v instanceof Long l) {
      return l;
    }
    if (v instanceof Integer n) {
      return n;
    }
    if (v instanceof Short s) {
      return s;
    }
    if (v instanceof Byte b) {
      return b;
    }
    return super.readLong(index);
  }

  @Override
  protected @Nullable Long readLongOrNull(int index) {
    Object v = current.getValue(index);
    if (v == null) {
      return null;
    }
    if (v instanceof Long l) {
      return l;
    }
    if (v instanceof Integer n) {
      return (long) n;
    }
    if (v instanceof Short s) {
      return (long) s;
    }
    if (v instanceof Byte b) {
      return (long) b;
    }
    return super.readLongOrNull(index);
  }

  @Override
  protected double readDouble(int index) {
    Object v = current.getValue(index);
    if (v == null) {
      throw nullColumn(index);
    }
    if (v instanceof Double d) {
      return d;
    }
    if (v instanceof Float f) {
      return f;
    }
    if (v instanceof Number n) {
      return n.doubleValue();
    }
    return super.readDouble(index);
  }

  @Override
  protected @Nullable Double readDoubleOrNull(int index) {
    Object v = current.getValue(index);
    if (v == null) {
      return null;
    }
    if (v instanceof Double d) {
      return d;
    }
    if (v instanceof Number n) {
      return n.doubleValue();
    }
    return super.readDoubleOrNull(index);
  }

  @Override
  protected boolean readBool(int index) {
    Object v = current.getValue(index);
    if (v == null) {
      throw nullColumn(index);
    }
    if (v instanceof Boolean b) {
      return b;
    }
    return super.readBool(index);
  }

  @Override
  protected @Nullable Boolean readBoolOrNull(int index) {
    Object v = current.getValue(index);
    if (v == null) {
      return null;
    }
    if (v instanceof Boolean b) {
      return b;
    }
    return super.readBoolOrNull(index);
  }

  @Override
  protected @Nullable Object raw(int index) {
    Object v = current.getValue(index);
    if (v instanceof Numeric n) {
      return n.bigDecimalValue();
    }
    if (v instanceof Buffer b) {
      return b.getBytes();
    }
    return v;
  }
}
