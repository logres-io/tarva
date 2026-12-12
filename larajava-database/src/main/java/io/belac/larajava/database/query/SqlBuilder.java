package io.belac.larajava.database.query;

import io.belac.larajava.database.In;
import io.belac.larajava.database.Raw;
import java.util.Arrays;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// SQL text and the values for its `?` placeholders, written in order. Each part of a [Query]
/// (its wheres, its orders, …) is one of these, and so is each compiled statement.
///
/// Nothing is allocated until the first write. A raw fragment written into an empty part is
/// kept as the string it is, without copying; the values sit in a plain array, which a
/// statement sized up front ([#SqlBuilder(int, int)]) hands to the database without copying.
final class SqlBuilder {

  private static final @Nullable Object[] NO_ARGS = new Object[0];
  /// A part that was never written to; shared, and only ever read.
  static final SqlBuilder EMPTY = new SqlBuilder();
  /// Text capacity of a part when it is first written to: one or two conditions.
  private static final int PART_CAPACITY = 32;

  private final int textCapacity;
  /// The whole text, while it is one raw fragment written into an empty part.
  private @Nullable String fixed;
  private @Nullable StringBuilder sql;
  private @Nullable Object[] args;
  private int argCount;

  /// A part of a query, sized when first written to.
  SqlBuilder() {
    this.textCapacity = PART_CAPACITY;
    this.args = NO_ARGS;
  }

  /// A statement whose text and values are about this long.
  SqlBuilder(int textCapacity, int argCapacity) {
    this.textCapacity = textCapacity;
    this.args = argCapacity == 0 ? NO_ARGS : new Object[argCapacity];
  }

  /// Throws when `value` cannot stand for one `?` ([In] belongs to raw SQL only) or is a [Raw]
  /// whose placeholders do not match its values. Callers check before writing anything, so a
  /// refused value leaves a query unchanged.
  static void checkValue(@Nullable Object value) {
    if (value instanceof In) {
      throw new IllegalArgumentException(
          "DB.in(...) is for raw SQL; use whereIn(column, values) in the query builder");
    }
    if (value instanceof Raw raw) {
      checkRaw(raw.sql(), raw.args());
    }
  }

  /// Throws when a raw fragment holding [In] or [Raw] values has a different number of `?`
  /// placeholders than values. Other fragments are bound as they are, and the database checks
  /// their count.
  static void checkRaw(String fragment, List<? extends @Nullable Object> values) {
    if (!needsExpanding(values)) {
      return;
    }
    int count = 0;
    int i = 0;
    while (i < fragment.length()) {
      int end = skipQuoted(fragment, i);
      if (end > i) {
        i = end;
      } else {
        count += fragment.charAt(i) == '?' ? 1 : 0;
        i++;
      }
    }
    if (count != values.size()) {
      throw new IllegalArgumentException(
          "the number of ? placeholders in the raw SQL does not match the " + values.size()
              + " values given");
    }
    for (int k = 0; k < values.size(); k++) {
      if (values.get(k) instanceof Raw raw) {
        checkRaw(raw.sql(), raw.args());
      }
    }
  }

  /// [#checkRaw(String, List)] for varargs.
  static void checkRaw(String fragment, @Nullable Object[] values) {
    if (needsExpanding(values)) {
      checkRaw(fragment, Arrays.asList(values));
    }
  }

  /// Where the quoted text starting at `i` ends, or `i` when no quote starts there.
  private static int skipQuoted(String fragment, int i) {
    char c = fragment.charAt(i);
    if (c != '\'' && c != '"' && c != '`') {
      return i;
    }
    int end = fragment.indexOf(c, i + 1);
    return end < 0 ? fragment.length() : end + 1;
  }

  boolean isEmpty() {
    String f = fixed;
    if (f != null) {
      return f.isEmpty();
    }
    return sql == null || sql.isEmpty();
  }

  /// The length of the text so far.
  int length() {
    String f = fixed;
    if (f != null) {
      return f.length();
    }
    StringBuilder sb = sql;
    return sb == null ? 0 : sb.length();
  }

  /// The number of values so far.
  int argCount() {
    return argCount;
  }

  SqlBuilder append(String text) {
    text().append(text);
    return this;
  }

  SqlBuilder append(char c) {
    text().append(c);
    return this;
  }

  /// Appends a name already checked by [io.belac.larajava.database.Identifiers], in `quote`s:
  /// `users.id` → `"users"."id"`.
  SqlBuilder quoted(char quote, String name) {
    StringBuilder sb = text();
    sb.append(quote);
    int from = 0;
    int dot = name.indexOf('.');
    while (dot >= 0) {
      sb.append(name, from, dot).append(quote).append('.').append(quote);
      from = dot + 1;
      dot = name.indexOf('.', from);
    }
    sb.append(name, from, name.length()).append(quote);
    return this;
  }

  /// Appends another part's text and values.
  SqlBuilder append(SqlBuilder part) {
    String f = part.fixed;
    if (f != null) {
      text().append(f);
    } else if (part.sql != null) {
      text().append(part.sql);
    }
    if (part.argCount > 0) {
      addAll(part.args, part.argCount);
    }
    return this;
  }

  /// A value: a `?` bound to it, or the SQL of a [Raw] with the raw's own values.
  SqlBuilder value(@Nullable Object value) {
    checkValue(value);
    if (value instanceof Raw raw) {
      return raw(raw.sql(), raw.args());
    }
    text().append('?');
    add(value);
    return this;
  }

  /// A raw fragment with its values. A value that is an [In] becomes one `?` per item, and one
  /// that is a [Raw] is written in place, so the result always has one `?` per bound value.
  /// Only then is the fragment scanned (skipping quoted text); otherwise it is copied as is.
  SqlBuilder raw(String fragment, List<? extends @Nullable Object> values) {
    if (!needsExpanding(values)) {
      plain(fragment);
      for (int i = 0; i < values.size(); i++) {
        add(values.get(i));
      }
      return this;
    }
    checkRaw(fragment, values);
    StringBuilder out = text();
    int arg = 0;
    int n = fragment.length();
    int i = 0;
    while (i < n) {
      char c = fragment.charAt(i);
      int end = skipQuoted(fragment, i);
      if (end > i) {
        out.append(fragment, i, end);
        i = end;
      } else if (c == '?') {
        Object v = values.get(arg++);
        if (v instanceof In in) {
          for (int k = 0; k < in.values().size(); k++) {
            out.append(k == 0 ? "?" : ", ?");
            add(in.values().get(k));
          }
        } else {
          value(v);
        }
        i++;
      } else {
        out.append(c);
        i++;
      }
    }
    return this;
  }

  /// [#raw(String, List)] for varargs.
  SqlBuilder raw(String fragment, @Nullable Object[] values) {
    if (needsExpanding(values)) {
      return raw(fragment, Arrays.asList(values));
    }
    plain(fragment);
    if (values.length > 0) {
      addAll(values, values.length);
    }
    return this;
  }

  /// Writes a fragment as it is; kept without copying when the part is still empty.
  private void plain(String fragment) {
    if (fixed == null && sql == null) {
      fixed = fragment;
    } else {
      text().append(fragment);
    }
  }

  void clear() {
    fixed = null;
    if (sql != null) {
      sql.setLength(0);
    }
    // A new array, never a cleared one: the old one may have gone to the database.
    args = NO_ARGS;
    argCount = 0;
  }

  String sql() {
    String f = fixed;
    if (f != null) {
      return f;
    }
    return sql == null ? "" : sql.toString();
  }

  /// The bound values, for the database: the array itself when it is exactly full (a full
  /// array is replaced, never written to, by a later value), otherwise a copy.
  @Nullable Object[] args() {
    if (argCount == args.length) {
      return args;
    }
    return argCount == 0 ? NO_ARGS : Arrays.copyOf(args, argCount);
  }

  Sql toSql() {
    return new Sql(sql(), Arrays.asList(args()));
  }

  private StringBuilder text() {
    StringBuilder sb = sql;
    if (sb == null) {
      String f = fixed;
      if (f != null) {
        sb = new StringBuilder(f.length() + PART_CAPACITY).append(f);
        fixed = null;
      } else {
        sb = new StringBuilder(textCapacity);
      }
      sql = sb;
    }
    return sb;
  }

  private void add(@Nullable Object value) {
    if (argCount == args.length) {
      args = Arrays.copyOf(args, Math.max(2, argCount * 2));
    }
    args[argCount++] = value;
  }

  private void addAll(@Nullable Object[] values, int count) {
    int needed = argCount + count;
    if (needed > args.length) {
      args = Arrays.copyOf(args, Math.max(needed, argCount * 2));
    }
    System.arraycopy(values, 0, args, argCount, count);
    argCount = needed;
  }

  private static boolean needsExpanding(List<? extends @Nullable Object> values) {
    for (int i = 0; i < values.size(); i++) {
      Object v = values.get(i);
      if (v instanceof In || v instanceof Raw) {
        return true;
      }
    }
    return false;
  }

  private static boolean needsExpanding(@Nullable Object[] values) {
    for (Object v : values) {
      if (v instanceof In || v instanceof Raw) {
        return true;
      }
    }
    return false;
  }

  /// The SQL only, never the values.
  @Override
  public String toString() {
    return sql();
  }
}
