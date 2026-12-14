package dev.seroni.database.query;

import org.jspecify.annotations.Nullable;

/// Multi-condition SQL `JOIN ... ON (...)` builder passed to [Query#joinOn] and
/// [Query#leftJoinOn].
public final class JoinClause {

  private final Grammar grammar;
  private final SqlBuilder sql = new SqlBuilder();
  private boolean hasCondition;

  JoinClause(Grammar grammar) {
    this.grammar = grammar;
  }

  public JoinClause on(String first, String operator, String second) {
    return appendColumnCondition(" and ", first, operator, second);
  }

  public JoinClause orOn(String first, String operator, String second) {
    return appendColumnCondition(" or ", first, operator, second);
  }

  public JoinClause where(String column, String operator, @Nullable Object value) {
    return appendValueCondition(" and ", column, operator, value);
  }

  public JoinClause orWhere(String column, String operator, @Nullable Object value) {
    return appendValueCondition(" or ", column, operator, value);
  }

  public JoinClause whereNull(String column) {
    connector(" and ");
    sql.append(grammar.wrap(column)).append(" is null");
    return this;
  }

  public JoinClause whereNotNull(String column) {
    connector(" and ");
    sql.append(grammar.wrap(column)).append(" is not null");
    return this;
  }

  private JoinClause appendColumnCondition(
      String link, String first, String operator, String second) {
    connector(link);
    sql.append(grammar.wrap(first))
        .append(' ')
        .append(Grammar.operator(operator))
        .append(' ')
        .append(grammar.wrap(second));
    return this;
  }

  private JoinClause appendValueCondition(
      String link, String column, String operator, @Nullable Object value) {
    connector(link);
    sql.append(grammar.wrap(column))
        .append(' ')
        .append(Grammar.operator(operator))
        .append(' ')
        .value(value);
    return this;
  }

  private void connector(String link) {
    if (hasCondition) {
      sql.append(link);
    }
    hasCondition = true;
  }

  boolean isEmpty() {
    return !hasCondition;
  }

  SqlBuilder sql() {
    return sql;
  }
}
