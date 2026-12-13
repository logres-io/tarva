package io.belac.larajava.database.model;

import io.belac.larajava.database.Dialect;
import io.belac.larajava.database.Identifiers;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// The [ModelShape] of each model, built once per class. Model queries always select every
/// column as `table.column`, so a join never hides or renames a column the mapper reads.
///
/// The text is exactly what the query builder writes for the same query (the model tests
/// compare the statements), so a query may start from it, or run it, instead of building it.
final class ModelColumns extends ClassValue<ModelShape> {

  private static final ModelColumns SHAPES = new ModelColumns();

  private ModelColumns() {}

  /// The shape of the model `type`.
  static ModelShape of(Class<?> type) {
    return SHAPES.get(type);
  }

  @Override
  protected ModelShape computeValue(Class<?> type) {
    ModelMeta<?> meta = ModelMeta.of(type);
    List<String> columns = meta.columns();
    String table = meta.table();
    String key = meta.keyColumn();
    String[] qualified = new String[columns.size()];
    List<String> saved = new ArrayList<>(columns.size());
    for (int i = 0; i < qualified.length; i++) {
      String column = columns.get(i);
      qualified[i] = table + "." + column;
      if (!column.equals(key) && !column.equals(meta.createdAtColumn())) {
        saved.add(column);
      }
    }
    Dialect[] dialects = Dialect.values();
    String[] selects = new String[dialects.length];
    String[] finds = new String[dialects.length];
    @Nullable String[] saves = new String[dialects.length];
    String[] deletes = new String[dialects.length];
    for (Dialect dialect : dialects) {
      int d = dialect.ordinal();
      String quotedTable = Identifiers.quote(dialect, table);
      String whereKey = " where " + Identifiers.quote(dialect, key) + " = ?";
      StringBuilder select = new StringBuilder(qualified.length * 24);
      for (int i = 0; i < qualified.length; i++) {
        select.append(i == 0 ? "" : ", ").append(Identifiers.quote(dialect, qualified[i]));
      }
      selects[d] = select.toString();
      String softDelete = meta.softDeleteColumn();
      String softDeleteClause = softDelete == null
          ? ""
          : " and " + Identifiers.quote(dialect, table + "." + softDelete) + " is null";
      finds[d] = "select " + select + " from " + quotedTable + " where "
          + Identifiers.quote(dialect, table + "." + key) + " = ?" + softDeleteClause + " limit ?";
      saves[d] = saved.isEmpty() ? null : update(dialect, quotedTable, saved) + whereKey;
      deletes[d] = "delete from " + quotedTable + whereKey;
    }
    return new ModelShape(
        qualified, selects, finds, saved.toArray(new String[0]), saves, deletes);
  }

  private static String update(Dialect dialect, String quotedTable, List<String> columns) {
    StringBuilder sql = new StringBuilder("update ").append(quotedTable).append(" set ");
    for (int i = 0; i < columns.size(); i++) {
      sql.append(i == 0 ? "" : ", ")
          .append(Identifiers.quote(dialect, columns.get(i)))
          .append(" = ?");
    }
    return sql.toString();
  }
}
