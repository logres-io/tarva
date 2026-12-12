package io.belac.larajava.database.model;

import io.belac.larajava.ValueBased;
import io.belac.larajava.database.Dialect;
import org.jspecify.annotations.Nullable;

/// The SQL a model's queries are built from, made once per model class by [ModelColumns], so a
/// query does not quote the same names again each time. Models have fixed columns, so these
/// never change. Each statement is exactly the text the query builder writes for it.
///
/// @param qualified each column as `table.column`, in component order
/// @param selects the quoted select list (`"posts"."id", "posts"."user_id", …`), by dialect
/// @param finds `Models.find`: the select list, `where table.key = ? limit ?`, by dialect
/// @param saved the columns `Models.save` writes: all but the key and `created_at`
/// @param saves `Models.save`: `update table set column = ?, … where key = ?`, by dialect;
///     empty when there is no column to write
/// @param deletes `Models.delete`: `delete from table where key = ?`, by dialect
@ValueBased
record ModelShape(
    String[] qualified,
    String[] selects,
    String[] finds,
    String[] saved,
    @Nullable String[] saves,
    String[] deletes) {

  /// The quoted select list for `dialect`.
  String select(Dialect dialect) {
    return selects[dialect.ordinal()];
  }

  /// The find-by-key statement for `dialect`; bind the key and the limit, 1.
  String find(Dialect dialect) {
    return finds[dialect.ordinal()];
  }

  /// The save statement for `dialect`, or null when the model has no column to write; bind
  /// the value of each [#saved] column, then the key.
  @Nullable String save(Dialect dialect) {
    return saves[dialect.ordinal()];
  }

  /// The delete-by-key statement for `dialect`; bind the key.
  String delete(Dialect dialect) {
    return deletes[dialect.ordinal()];
  }
}
