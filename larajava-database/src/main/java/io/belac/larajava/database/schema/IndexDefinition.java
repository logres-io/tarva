package io.belac.larajava.database.schema;

import java.util.List;
import java.util.Locale;
import org.jspecify.annotations.Nullable;

/// A primary key, unique index or plain index on a table. The name defaults to
/// `{table}_{columns}_{kind}`, such as `users_email_unique`; [#name(String)] overrides it.
public final class IndexDefinition {

  private final IndexKind kind;
  private final List<String> columns;
  private @Nullable String name;

  IndexDefinition(IndexKind kind, List<String> columns) {
    if (columns.isEmpty()) {
      throw new IllegalArgumentException("an index needs at least one column");
    }
    this.kind = kind;
    this.columns = List.copyOf(columns);
  }

  /// Sets the name of the index or constraint.
  public IndexDefinition name(String name) {
    this.name = name;
    return this;
  }

  IndexKind kind() {
    return kind;
  }

  List<String> columns() {
    return columns;
  }

  String nameFor(String table) {
    String given = name;
    if (given != null) {
      return given;
    }
    return (table + "_" + String.join("_", columns) + "_" + kind.suffix())
        .replace('.', '_')
        .toLowerCase(Locale.ROOT);
  }
}
