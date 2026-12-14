package dev.seroni.database.schema;

/// The kinds of column a [Blueprint] can add. The grammar maps each to a type per dialect.
enum ColumnKind {
  INCREMENTS,
  BIG_INCREMENTS,
  INTEGER,
  BIG_INTEGER,
  SMALL_INTEGER,
  TINY_INTEGER,
  FLOAT,
  DOUBLE,
  DECIMAL,
  BOOLEAN,
  STRING,
  CHAR,
  TEXT,
  MEDIUM_TEXT,
  LONG_TEXT,
  ENUM,
  JSON,
  JSONB,
  DATE,
  TIME,
  DATE_TIME,
  TIMESTAMP,
  BINARY,
  UUID,
  ULID,
  FOREIGN_ID,
  VECTOR;

  /// A key that numbers itself; its type already says `primary key`.
  boolean autoIncrement() {
    return this == INCREMENTS || this == BIG_INCREMENTS;
  }

  /// Whether `unsigned` means something (MySQL and MariaDB).
  boolean numeric() {
    return switch (this) {
      case INTEGER, BIG_INTEGER, SMALL_INTEGER, TINY_INTEGER, FLOAT, DOUBLE, DECIMAL,
          FOREIGN_ID -> true;
      default -> false;
    };
  }

  /// Whether `length(n)` applies.
  boolean sized() {
    return this == STRING || this == CHAR;
  }

  /// A date and time, which MySQL keeps with microseconds.
  boolean dateTime() {
    return this == DATE_TIME || this == TIMESTAMP;
  }
}
