package io.belac.larajava.database;

import io.belac.larajava.database.model.ModelMeta;
import java.util.List;

/// Recognises a statement that starts with a model's own select list, as every model query
/// does: `select "posts"."id", "posts"."user_id", … ` followed by ` from ` or by more columns.
/// The first columns of its result are then exactly the model's columns, in order, so their
/// positions are known without reading the labels from the driver.
///
/// Checked character by character against the model's table and columns, allocating nothing.
/// A statement written any other way (`select distinct`, `*`, other columns first) is simply
/// not recognised, and its labels are read as usual.
final class ModelSelect {

  private static final String SELECT = "select ";

  private ModelSelect() {}

  static boolean startsWithColumns(String sql, Dialect dialect, ModelMeta<?> meta) {
    if (!sql.startsWith(SELECT)) {
      return false;
    }
    char quote = dialect.identifierQuote();
    String table = meta.table();
    List<String> columns = meta.columns();
    int at = SELECT.length();
    for (int i = 0; i < columns.size(); i++) {
      if (i > 0) {
        if (!sql.startsWith(", ", at)) {
          return false;
        }
        at += 2;
      }
      at = quoted(sql, at, quote, table);
      if (at < 0 || at >= sql.length() || sql.charAt(at) != '.') {
        return false;
      }
      at = quoted(sql, at + 1, quote, columns.get(i));
      if (at < 0) {
        return false;
      }
    }
    return sql.startsWith(", ", at) || sql.startsWith(" from ", at);
  }

  /// Where `name` in quotes, starting at `at`, ends; -1 when it is not there.
  private static int quoted(String sql, int at, char quote, String name) {
    int end = at + name.length() + 2;
    if (end > sql.length()
        || sql.charAt(at) != quote
        || !sql.startsWith(name, at + 1)
        || sql.charAt(end - 1) != quote) {
      return -1;
    }
    return end;
  }
}
