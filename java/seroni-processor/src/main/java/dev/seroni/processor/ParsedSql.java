package dev.seroni.processor;

import java.util.List;
import java.util.Set;

/// Result of lexing a `@Sql` or `@SqlFile` statement at compile time.
final class ParsedSql {

  final String rewrittenSql;
  final List<String> paramNames;
  final boolean mutation;
  final Set<String> referencedTables;

  ParsedSql(
      String rewrittenSql,
      List<String> paramNames,
      boolean mutation,
      Set<String> referencedTables) {
    this.rewrittenSql = rewrittenSql;
    this.paramNames = List.copyOf(paramNames);
    this.mutation = mutation;
    this.referencedTables = Set.copyOf(referencedTables);
  }
}
