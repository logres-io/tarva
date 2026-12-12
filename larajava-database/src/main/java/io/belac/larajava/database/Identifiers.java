package io.belac.larajava.database;

/// Table and column names: checked, then quoted for a dialect.
///
/// A valid identifier is `[A-Za-z_][A-Za-z0-9_]*`, optionally qualified once as `table.column`.
/// Anything else is refused, so a name taken from user input can never carry SQL.
public final class Identifiers {

  private Identifiers() {}

  /// Whether `name` is a plain or `table.column` identifier.
  public static boolean isValid(String name) {
    int n = name.length();
    int partStart = 0;
    boolean dotSeen = false;
    for (int i = 0; i < n; i++) {
      char c = name.charAt(i);
      if (c == '.') {
        if (dotSeen || i == partStart) {
          return false;
        }
        dotSeen = true;
        partStart = i + 1;
      } else if (i == partStart ? !isStart(c) : !isPart(c)) {
        return false;
      }
    }
    return n > partStart;
  }

  /// Returns `name` when it is valid, else throws [IllegalArgumentException].
  public static String check(String name) {
    if (!isValid(name)) {
      throw new IllegalArgumentException(
          "'" + name + "' is not a valid table or column name: use letters, digits and _, "
              + "optionally as table.column");
    }
    return name;
  }

  /// The identifier quoted for `dialect`: `users.id` → `"users"."id"` (or with backticks on
  /// MySQL and MariaDB). Throws [IllegalArgumentException] for an invalid name.
  public static String quote(Dialect dialect, String name) {
    check(name);
    char q = dialect.identifierQuote();
    StringBuilder sb = new StringBuilder(name.length() + 4);
    sb.append(q);
    for (int i = 0; i < name.length(); i++) {
      char c = name.charAt(i);
      if (c == '.') {
        sb.append(q).append('.').append(q);
      } else {
        sb.append(c);
      }
    }
    return sb.append(q).toString();
  }

  private static boolean isStart(char c) {
    return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c == '_';
  }

  private static boolean isPart(char c) {
    return isStart(c) || (c >= '0' && c <= '9');
  }
}
