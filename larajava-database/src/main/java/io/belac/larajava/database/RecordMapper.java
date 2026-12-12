package io.belac.larajava.database;

import java.lang.annotation.Annotation;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Constructor;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/// Maps rows to a record through its canonical constructor.
///
/// Each component reads the snake_case column of its name (`createdAt` → `created_at`), or the
/// column named by [Column]. Extra columns are ignored. `NULL` is accepted only by a component
/// marked `@Nullable` or typed `Optional`; primitives never accept it.
///
/// Everything reflective happens once per class, here. Per query, [#bind(Row)] finds the column
/// positions once; per row, values are read by position into one reused argument array. The
/// positions found for the last statement are kept ([ColumnPositions]), so running the same
/// statement again reads no column labels (on SQLite each label is a native call and three
/// objects).
final class RecordMapper<T> implements RowMapper<T> {

  private final Class<T> type;
  private final String[] columns;
  private final String[] components;
  private final ValueKind[] kinds;
  private final Class<?>[] classes;
  private final boolean[] nullable;
  private final boolean[] optional;
  /// The canonical constructor as `(Object[]) -> Object`.
  private final MethodHandle constructor;
  /// The positions found for the statement bound last, shared by every thread.
  private volatile @Nullable ColumnPositions last;

  private RecordMapper(
      Class<T> type,
      String[] columns,
      String[] components,
      ValueKind[] kinds,
      Class<?>[] classes,
      boolean[] nullable,
      boolean[] optional,
      MethodHandle constructor) {
    this.type = type;
    this.columns = columns;
    this.components = components;
    this.kinds = kinds;
    this.classes = classes;
    this.nullable = nullable;
    this.optional = optional;
    this.constructor = constructor;
  }

  static <T> RecordMapper<T> of(Class<T> type) {
    RecordComponent[] rc = type.getRecordComponents();
    int n = rc.length;
    String[] columns = new String[n];
    String[] names = new String[n];
    ValueKind[] kinds = new ValueKind[n];
    Class<?>[] classes = new Class<?>[n];
    boolean[] nullable = new boolean[n];
    boolean[] optional = new boolean[n];
    Class<?>[] params = new Class<?>[n];
    for (int i = 0; i < n; i++) {
      RecordComponent c = rc[i];
      params[i] = c.getType();
      names[i] = c.getName();
      Column column = c.getAnnotation(Column.class);
      columns[i] = column != null ? column.value() : snakeCase(c.getName());
      Class<?> valueType = c.getType();
      if (valueType == Optional.class) {
        optional[i] = true;
        valueType = optionalArgument(type, c);
      }
      kinds[i] = ValueKind.of(valueType);
      if (kinds[i] == ValueKind.UNSUPPORTED) {
        throw new IllegalArgumentException(
            type.getSimpleName() + "." + c.getName() + " has type " + valueType.getName()
                + ", which cannot be read from a column");
      }
      classes[i] = valueType;
      nullable[i] = !valueType.isPrimitive() && (optional[i] || isNullable(c));
    }
    return new RecordMapper<>(
        type, columns, names, kinds, classes, nullable, optional, constructor(type, params));
  }

  private static MethodHandle constructor(Class<?> type, Class<?>[] params) {
    try {
      Constructor<?> ctor = type.getDeclaredConstructor(params);
      if (!ctor.trySetAccessible()) {
        throw new IllegalArgumentException(
            "cannot use the constructor of " + type.getName()
                + ": make the record public or open its package");
      }
      MethodHandle mh = MethodHandles.lookup().unreflectConstructor(ctor);
      return mh.asSpreader(Object[].class, params.length)
          .asType(MethodType.methodType(Object.class, Object[].class));
    } catch (NoSuchMethodException | IllegalAccessException e) {
      throw new IllegalArgumentException("cannot use the constructor of " + type.getName(), e);
    }
  }

  private static Class<?> optionalArgument(Class<?> record, RecordComponent c) {
    Type generic = c.getGenericType();
    if (generic instanceof ParameterizedType p
        && p.getActualTypeArguments()[0] instanceof Class<?> arg) {
      return arg;
    }
    throw new IllegalArgumentException(
        record.getSimpleName() + "." + c.getName() + " must be an Optional of a concrete type");
  }

  /// Any annotation named `Nullable` counts, on the type (jspecify) or the component.
  private static boolean isNullable(RecordComponent c) {
    for (Annotation a : c.getAnnotatedType().getAnnotations()) {
      if (a.annotationType().getSimpleName().equals("Nullable")) {
        return true;
      }
    }
    for (Annotation a : c.getAnnotations()) {
      if (a.annotationType().getSimpleName().equals("Nullable")) {
        return true;
      }
    }
    return false;
  }

  /// `createdAt` → `created_at`, `userID` → `user_id`, `httpURLValue` → `http_url_value`.
  static String snakeCase(String name) {
    StringBuilder sb = new StringBuilder(name.length() + 4);
    for (int i = 0; i < name.length(); i++) {
      char c = name.charAt(i);
      if (Character.isUpperCase(c)) {
        boolean afterLower = i > 0 && !Character.isUpperCase(name.charAt(i - 1));
        boolean beforeLower = i > 0 && i + 1 < name.length()
            && Character.isLowerCase(name.charAt(i + 1));
        if (afterLower || beforeLower) {
          sb.append('_');
        }
        sb.append(Character.toLowerCase(c));
      } else {
        sb.append(c);
      }
    }
    return sb.toString();
  }

  /// Finds each component's column in the result once per query, or takes the positions found
  /// for the same statement last time.
  @Override
  public BoundRecordMapper<T> bind(Row row) {
    if (!(row instanceof JdbcRow jdbc)) {
      return new BoundRecordMapper<>(this, positions(row));
    }
    String sql = jdbc.sql();
    ColumnPositions known = last;
    if (known != null && known.sql().equals(sql)) {
      return new BoundRecordMapper<>(this, known.index());
    }
    int[] index = positions(row);
    if (ColumnPositions.appliesTo(sql)) {
      last = new ColumnPositions(sql, index);
    }
    return new BoundRecordMapper<>(this, index);
  }

  private int[] positions(Row row) {
    int[] index = new int[columns.length];
    for (int i = 0; i < columns.length; i++) {
      index[i] = row.columnIndex(columns[i]);
      if (index[i] < 0) {
        throw new IllegalStateException(
            type.getSimpleName() + "." + components[i] + " needs column '" + columns[i]
                + "', which the result does not have");
      }
    }
    return index;
  }

  @Override
  public T map(Row row) {
    return bind(row).map(row);
  }

  /// Reads one row into `args` and calls the constructor. `args` is reused across rows.
  T construct(Row row, int[] index, @Nullable Object[] args) {
    for (int i = 0; i < args.length; i++) {
      Object v = row.value(index[i], kinds[i], classes[i]);
      if (v == null && !nullable[i]) {
        throw new IllegalStateException(
            "column '" + columns[i] + "' is NULL but " + type.getSimpleName() + "."
                + components[i] + " is not @Nullable");
      }
      args[i] = optional[i] ? Optional.ofNullable(v) : v;
    }
    try {
      return type.cast((Object) constructor.invokeExact(args));
    } catch (RuntimeException | Error e) {
      throw e;
    } catch (Throwable e) {
      throw new IllegalStateException("cannot construct " + type.getSimpleName(), e);
    }
  }
}
