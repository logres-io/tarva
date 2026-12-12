package io.belac.larajava.database;

import io.belac.larajava.ValueBased;

/// Where a record's components were found in the result of one statement: the positions
/// [RecordMapper] remembers so the next run of the same statement need not read the column
/// labels again. Never changed after it is made, so threads may share it.
///
/// Kept only for a statement whose columns are fixed by its text ([#appliesTo]): a `select` or
/// `with` with no `*` anywhere. Its select list then decides which column is at which
/// position, whatever the schema; at most the case of a label can follow a renamed column,
/// and the lookup ignores case after an exact match.
///
/// @param sql the statement
/// @param index the position of each component's column, in component order
@ValueBased
record ColumnPositions(String sql, int[] index) {

  /// Whether the columns of `sql`'s result are fixed by its text.
  static boolean appliesTo(String sql) {
    int i = 0;
    while (i < sql.length() && Character.isWhitespace(sql.charAt(i))) {
      i++;
    }
    boolean query = sql.regionMatches(true, i, "select", 0, 6)
        || sql.regionMatches(true, i, "with", 0, 4);
    return query && sql.indexOf('*') < 0;
  }
}
