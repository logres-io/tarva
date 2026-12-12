package io.belac.larajava.database;

/// The SQL dialect of a database, chosen by the scheme of `DATABASE_URL`.
public enum Dialect {
  POSTGRES('"'),
  MYSQL('`'),
  MARIADB('`'),
  SQLITE('"');

  private final char quote;

  Dialect(char quote) {
    this.quote = quote;
  }

  /// The character identifiers are quoted with: `"` on PostgreSQL and SQLite, a backtick on
  /// MySQL and MariaDB.
  public char identifierQuote() {
    return quote;
  }
}
