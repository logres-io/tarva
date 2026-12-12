package io.belac.larajava.database;

import io.belac.larajava.ValueBased;
import io.belac.larajava.validation.InputMeta;
import io.belac.larajava.validation.Sometimes;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// An ordered list of column → value pairs, for inserts and updates.
///
/// ```java
/// Values.of("title", "Hello", "votes", 1)
/// Values.of("votes", DB.raw("votes + ?", 1))
/// ```
///
/// Columns are unique. Values may be `null`, any bindable value, or a [Raw] fragment.
@ValueBased
public final class Values {

  private static final Values EMPTY = new Values(new String[0], new Object[0]);

  private final String[] columns;
  private final @Nullable Object[] values;

  private Values(String[] columns, @Nullable Object[] values) {
    this.columns = columns;
    this.values = values;
  }

  /// Pairs of column name and value: `Values.of("title", "x", "votes", 1)`.
  public static Values of(@Nullable Object... columnsAndValues) {
    if (columnsAndValues.length % 2 != 0) {
      throw new IllegalArgumentException("Values.of takes column, value pairs");
    }
    int n = columnsAndValues.length / 2;
    if (n == 0) {
      return EMPTY;
    }
    String[] cols = new String[n];
    @Nullable Object[] vals = new Object[n];
    for (int i = 0; i < n; i++) {
      if (!(columnsAndValues[2 * i] instanceof String column)) {
        throw new IllegalArgumentException("Values.of: argument " + 2 * i + " must be a column name");
      }
      cols[i] = column;
      vals[i] = columnsAndValues[2 * i + 1];
    }
    checkUnique(cols);
    return new Values(cols, vals);
  }

  /// Like [#of(Object...)], for partial updates from a validated input: a value that is a
  /// [Sometimes] is unwrapped when present (possibly to `null`) and its pair is left out when
  /// absent; any other value is kept as it is.
  ///
  /// ```java
  /// Models.update(post, Values.ofPresent(Post_.TITLE, form.title(), Post_.BODY, form.body()))
  /// ```
  ///
  /// A column given twice is refused, whether or not its values are present.
  public static Values ofPresent(@Nullable Object... columnsAndValues) {
    if (columnsAndValues.length % 2 != 0) {
      throw new IllegalArgumentException("Values.ofPresent takes column, value pairs");
    }
    int n = columnsAndValues.length / 2;
    String[] cols = new String[n];
    for (int i = 0; i < n; i++) {
      if (!(columnsAndValues[2 * i] instanceof String column)) {
        throw new IllegalArgumentException(
            "Values.ofPresent: argument " + 2 * i + " must be a column name");
      }
      cols[i] = column;
    }
    checkUnique(cols);
    @Nullable Object[] vals = new Object[n];
    int kept = 0;
    for (int i = 0; i < n; i++) {
      @Nullable Object value = columnsAndValues[2 * i + 1];
      if (value instanceof Sometimes<?> sometimes) {
        if (!sometimes.present()) {
          continue;
        }
        value = sometimes.value();
      }
      cols[kept] = cols[i];
      vals[kept] = value;
      kept++;
    }
    if (kept == 0) {
      return EMPTY;
    }
    return kept == n
        ? new Values(cols, vals)
        : new Values(Arrays.copyOf(cols, kept), Arrays.copyOf(vals, kept));
  }

  /// The entries of a map, in its iteration order (use a `LinkedHashMap` to choose it).
  public static Values of(Map<String, ?> map) {
    if (map.isEmpty()) {
      return EMPTY;
    }
    String[] cols = new String[map.size()];
    @Nullable Object[] vals = new Object[map.size()];
    int i = 0;
    for (Map.Entry<String, ?> e : map.entrySet()) {
      cols[i] = e.getKey();
      vals[i] = e.getValue();
      i++;
    }
    return new Values(cols, vals);
  }

  /// Extracts column values from a validated `@Input(fills = Model.class)` record, omitting
  /// `@Fill(skip = true)` components and absent `Sometimes` fields.
  public static <T extends Record> Values from(T form) {
    @SuppressWarnings("unchecked")
    InputMeta<T> meta = (InputMeta<T>) InputMeta.of(form.getClass());
    return of(meta.fillValues(form));
  }

  private static void checkUnique(String[] cols) {
    for (int i = 1; i < cols.length; i++) {
      for (int j = 0; j < i; j++) {
        if (cols[i].equals(cols[j])) {
          throw new IllegalArgumentException("column '" + cols[i] + "' is given twice");
        }
      }
    }
  }

  public int size() {
    return columns.length;
  }

  public boolean isEmpty() {
    return columns.length == 0;
  }

  /// The column at `index`, in the order given.
  public String column(int index) {
    return columns[index];
  }

  /// The value at `index`, in the order given.
  public @Nullable Object value(int index) {
    return values[index];
  }

  /// The columns in order, read-only.
  public List<String> columns() {
    return Collections.unmodifiableList(Arrays.asList(columns));
  }

  /// The values in order, read-only.
  public List<@Nullable Object> values() {
    return Collections.unmodifiableList(Arrays.asList(values));
  }

  public boolean has(String column) {
    return indexOf(column) >= 0;
  }

  /// The value of `column`, or null when it is absent (or set to null).
  public @Nullable Object get(String column) {
    int i = indexOf(column);
    return i < 0 ? null : values[i];
  }

  /// These values with `column` set to `value`, replacing it if present.
  public Values with(String column, @Nullable Object value) {
    return with(new Values(new String[] {column}, new Object[] {value}));
  }

  /// These values followed by `more`; a column in both takes the value from `more`.
  public Values with(Values more) {
    if (more.isEmpty()) {
      return this;
    }
    String[] cols = Arrays.copyOf(columns, columns.length + more.columns.length);
    @Nullable Object[] vals = Arrays.copyOf(values, cols.length);
    int n = columns.length;
    for (int i = 0; i < more.columns.length; i++) {
      int at = indexOf(more.columns[i]);
      if (at >= 0) {
        vals[at] = more.values[i];
      } else {
        cols[n] = more.columns[i];
        vals[n] = more.values[i];
        n++;
      }
    }
    return new Values(Arrays.copyOf(cols, n), Arrays.copyOf(vals, n));
  }

  private int indexOf(String column) {
    for (int i = 0; i < columns.length; i++) {
      if (columns[i].equals(column)) {
        return i;
      }
    }
    return -1;
  }

  @Override
  public boolean equals(@Nullable Object o) {
    return o instanceof Values v
        && Arrays.equals(columns, v.columns)
        && Arrays.deepEquals(values, v.values);
  }

  @Override
  public int hashCode() {
    return 31 * Arrays.hashCode(columns) + Arrays.deepHashCode(values);
  }

  /// Names the columns only: values never go to logs.
  @Override
  public String toString() {
    return "Values" + Arrays.toString(columns);
  }
}
