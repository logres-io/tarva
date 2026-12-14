package dev.seroni.database.schema;

import java.util.List;
import org.jspecify.annotations.Nullable;

/// A column being added, with its modifiers. Columns are `NOT NULL` unless [#nullable()].
///
/// ```java
/// table.string("email").unique();
/// table.integer("votes").defaultValue(0);
/// table.foreignId("user_id").constrained().cascadeOnDelete();
/// ```
public final class ColumnDefinition {

  private final String name;
  private final ColumnKind kind;
  private int length = 255;
  private int total;
  private int places;
  private List<String> values = List.of();
  private boolean nullable;
  private boolean hasDefault;
  private @Nullable Object defaultValue;
  private boolean useCurrent;
  private boolean unsigned;
  private @Nullable String comment;
  private boolean primary;
  private boolean unique;
  private boolean index;
  private boolean change;
  private int vectorDimensions;
  private @Nullable String generatedExpression;
  private boolean generatedStored;
  private @Nullable ForeignKeyDefinition foreignKey;

  ColumnDefinition(String name, ColumnKind kind) {
    this.name = name;
    this.kind = kind;
  }

  /// Allows `NULL`.
  public ColumnDefinition nullable() {
    nullable = true;
    return this;
  }

  /// The value for new rows that give none: a string (written as an escaped SQL literal), a
  /// number, a boolean, or `DB.raw("current_timestamp")`, which is used as written (SQLite needs
  /// it in parentheses and gets them) and may take no arguments. DDL cannot bind values, so this is the one place a literal is inlined.
  public ColumnDefinition defaultValue(Object value) {
    SqlLiteral.check(value);
    defaultValue = value;
    hasDefault = true;
    useCurrent = false;
    return this;
  }

  /// Defaults to the time of the insert (`current_timestamp`).
  public ColumnDefinition useCurrent() {
    useCurrent = true;
    hasDefault = false;
    defaultValue = null;
    return this;
  }

  /// MySQL and MariaDB only; ignored elsewhere.
  public ColumnDefinition unsigned() {
    unsigned = true;
    return this;
  }

  /// The size of a `string` or `char` column.
  public ColumnDefinition length(int length) {
    if (!kind.sized()) {
      throw new IllegalStateException(
          "length applies to string and char columns, not to " + name);
    }
    if (length < 1) {
      throw new IllegalArgumentException("length must be at least 1, not " + length);
    }
    this.length = length;
    return this;
  }

  /// A comment on the column. SQLite has no column comments and drops it.
  public ColumnDefinition comment(String text) {
    comment = text;
    return this;
  }

  /// Makes this column the primary key.
  public ColumnDefinition primary() {
    primary = true;
    return this;
  }

  /// Adds a unique index, named `{table}_{column}_unique`.
  public ColumnDefinition unique() {
    unique = true;
    return this;
  }

  /// Marks this column as an alteration of an existing column in `Schema.alter(...)`.
  public ColumnDefinition change() {
    this.change = true;
    return this;
  }

  /// Defines a stored generated column (`GENERATED ALWAYS AS (<expression>) STORED`).
  public ColumnDefinition storedAs(String expression) {
    this.generatedExpression = expression;
    this.generatedStored = true;
    return this;
  }

  /// Defines a virtual generated column (`GENERATED ALWAYS AS (<expression>) VIRTUAL`).
  public ColumnDefinition virtualAs(String expression) {
    this.generatedExpression = expression;
    this.generatedStored = false;
    return this;
  }

  /// Adds an index, named `{table}_{column}_index`.
  public ColumnDefinition index() {
    index = true;
    return this;
  }

  /// Makes this column a foreign key to the table named by its own name: `user_id` points at
  /// `users(id)`. The table is the name without `_id`, made plural by adding `s` (`ies` after a
  /// consonant and `y`, `es` after `s`, `x`, `z`, `ch` or `sh`); use [#constrained(String)] when
  /// that is not right.
  public ForeignKeyDefinition constrained() {
    if (!name.endsWith("_id") || name.length() == 3) {
      throw new IllegalStateException("cannot tell what " + name + " points at: it does not end in"
          + " _id; use constrained(table) or references(table)");
    }
    return constrained(plural(name.substring(0, name.length() - 3)));
  }

  /// Makes this column a foreign key to `table(id)`.
  public ForeignKeyDefinition constrained(String table) {
    return references(table);
  }

  /// Makes this column a foreign key to `table(id)`.
  public ForeignKeyDefinition references(String table) {
    return references(table, "id");
  }

  /// Makes this column a foreign key to `table(column)`.
  public ForeignKeyDefinition references(String table, String column) {
    ForeignKeyDefinition fk = new ForeignKeyDefinition(List.of(name)).references(table, column);
    foreignKey = fk;
    return fk;
  }

  public String name() {
    return name;
  }

  ColumnDefinition withSize(int total, int places) {
    this.total = total;
    this.places = places;
    return this;
  }

  ColumnDefinition withDimensions(int dimensions) {
    this.vectorDimensions = dimensions;
    return this;
  }

  boolean isChange() {
    return change;
  }

  int vectorDimensions() {
    return vectorDimensions;
  }

  @Nullable String generatedExpression() {
    return generatedExpression;
  }

  boolean isGeneratedStored() {
    return generatedStored;
  }

  ColumnDefinition withValues(List<String> values) {
    this.values = List.copyOf(values);
    return this;
  }

  ColumnKind kind() {
    return kind;
  }

  int length() {
    return length;
  }

  int total() {
    return total;
  }

  int places() {
    return places;
  }

  List<String> values() {
    return values;
  }

  boolean isNullable() {
    return nullable;
  }

  boolean hasDefault() {
    return hasDefault;
  }

  @Nullable Object defaultValue() {
    return defaultValue;
  }

  boolean usesCurrent() {
    return useCurrent;
  }

  boolean isUnsigned() {
    return unsigned;
  }

  @Nullable String comment() {
    return comment;
  }

  boolean isPrimary() {
    return primary;
  }

  boolean isUnique() {
    return unique;
  }

  boolean isIndexed() {
    return index;
  }

  @Nullable ForeignKeyDefinition foreignKey() {
    return foreignKey;
  }

  private static String plural(String word) {
    boolean consonantY = word.endsWith("y") && word.length() > 1
        && "aeiou".indexOf(word.charAt(word.length() - 2)) < 0;
    if (consonantY) {
      return word.substring(0, word.length() - 1) + "ies";
    }
    if (word.endsWith("s") || word.endsWith("x") || word.endsWith("z") || word.endsWith("ch")
        || word.endsWith("sh")) {
      return word + "es";
    }
    return word + "s";
  }
}
