package io.belac.larajava.database;

import org.jspecify.annotations.Nullable;

/// Expands `DB.in(collection)` arguments: the `?` an [In] stands for becomes one `?` per item.
/// Placeholders inside quotes and comments are left alone. Statements without an [In] are not
/// touched, so they cost nothing here.
final class Placeholders {

  private Placeholders() {}

  static boolean hasIn(@Nullable Object[] args) {
    for (Object a : args) {
      if (a instanceof In) {
        return true;
      }
    }
    return false;
  }

  static String expand(String sql, @Nullable Object[] args) {
    StringBuilder sb = new StringBuilder(sql.length() + 16);
    int arg = 0;
    int n = sql.length();
    int i = 0;
    while (i < n) {
      char c = sql.charAt(i);
      if (c == '\'' || c == '"' || c == '`') {
        int end = sql.indexOf(c, i + 1);
        end = end < 0 ? n : end + 1;
        sb.append(sql, i, end);
        i = end;
      } else if (c == '-' && i + 1 < n && sql.charAt(i + 1) == '-') {
        int end = sql.indexOf('\n', i);
        end = end < 0 ? n : end;
        sb.append(sql, i, end);
        i = end;
      } else if (c == '/' && i + 1 < n && sql.charAt(i + 1) == '*') {
        int end = sql.indexOf("*/", i + 2);
        end = end < 0 ? n : end + 2;
        sb.append(sql, i, end);
        i = end;
      } else if (c == '?') {
        if (arg >= args.length) {
          throw mismatch(args.length);
        }
        if (args[arg++] instanceof In in) {
          for (int k = 0; k < in.values().size(); k++) {
            sb.append(k == 0 ? "?" : ", ?");
          }
        } else {
          sb.append('?');
        }
        i++;
      } else {
        sb.append(c);
        i++;
      }
    }
    if (arg != args.length) {
      throw mismatch(args.length);
    }
    return sb.toString();
  }

  static @Nullable Object[] flatten(@Nullable Object[] args) {
    int size = 0;
    for (Object a : args) {
      size += a instanceof In in ? in.values().size() : 1;
    }
    @Nullable Object[] flat = new Object[size];
    int k = 0;
    for (Object a : args) {
      if (a instanceof In in) {
        for (Object v : in.values()) {
          flat[k++] = v;
        }
      } else {
        flat[k++] = a;
      }
    }
    return flat;
  }

  private static IllegalArgumentException mismatch(int given) {
    return new IllegalArgumentException(
        "the number of ? placeholders does not match the " + given + " arguments given");
  }
}
