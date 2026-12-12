package io.belac.larajava.database.schema;

import java.util.List;
import java.util.Locale;
import org.jspecify.annotations.Nullable;

/// A foreign key: which columns point at which table and columns, and what happens on delete
/// and update. The name defaults to `{table}_{columns}_foreign`, such as `posts_user_id_foreign`.
public final class ForeignKeyDefinition {

  private final List<String> columns;
  private @Nullable String referencedTable;
  private List<String> referencedColumns = List.of("id");
  private @Nullable String name;
  private @Nullable ForeignAction onDelete;
  private @Nullable ForeignAction onUpdate;

  ForeignKeyDefinition(List<String> columns) {
    if (columns.isEmpty()) {
      throw new IllegalArgumentException("a foreign key needs at least one column");
    }
    this.columns = List.copyOf(columns);
  }

  /// Points the key at `table(columns)`; with no columns, at `table(id)`.
  public ForeignKeyDefinition references(String table, String... columns) {
    this.referencedTable = table;
    this.referencedColumns = columns.length == 0 ? List.of("id") : List.of(columns);
    return this;
  }

  /// Sets the name of the constraint.
  public ForeignKeyDefinition name(String name) {
    this.name = name;
    return this;
  }

  public ForeignKeyDefinition cascadeOnDelete() {
    onDelete = ForeignAction.CASCADE;
    return this;
  }

  public ForeignKeyDefinition restrictOnDelete() {
    onDelete = ForeignAction.RESTRICT;
    return this;
  }

  /// Sets the column to null when the row it points at is deleted; the column must be nullable.
  public ForeignKeyDefinition nullOnDelete() {
    onDelete = ForeignAction.SET_NULL;
    return this;
  }

  public ForeignKeyDefinition noActionOnDelete() {
    onDelete = ForeignAction.NO_ACTION;
    return this;
  }

  public ForeignKeyDefinition cascadeOnUpdate() {
    onUpdate = ForeignAction.CASCADE;
    return this;
  }

  public ForeignKeyDefinition restrictOnUpdate() {
    onUpdate = ForeignAction.RESTRICT;
    return this;
  }

  public ForeignKeyDefinition nullOnUpdate() {
    onUpdate = ForeignAction.SET_NULL;
    return this;
  }

  public ForeignKeyDefinition noActionOnUpdate() {
    onUpdate = ForeignAction.NO_ACTION;
    return this;
  }

  List<String> columns() {
    return columns;
  }

  String referencedTable() {
    String table = referencedTable;
    if (table == null) {
      throw new IllegalStateException("foreign key on " + String.join(", ", columns)
          + " does not say what it references: call references(table) or constrained()");
    }
    return table;
  }

  List<String> referencedColumns() {
    return referencedColumns;
  }

  @Nullable ForeignAction onDelete() {
    return onDelete;
  }

  @Nullable ForeignAction onUpdate() {
    return onUpdate;
  }

  String nameFor(String table) {
    String given = name;
    if (given != null) {
      return given;
    }
    return (table + "_" + String.join("_", columns) + "_foreign")
        .replace('.', '_')
        .toLowerCase(Locale.ROOT);
  }
}
