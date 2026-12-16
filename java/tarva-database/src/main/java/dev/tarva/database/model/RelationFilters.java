package dev.tarva.database.model;

import dev.tarva.database.Database;
import dev.tarva.database.query.Query;
import dev.tarva.database.query.Sql;
import java.util.Objects;
import java.util.function.UnaryOperator;
import org.jspecify.annotations.Nullable;

/// Correlated subquery builder for `has`, `doesntHave`, `whereHas`, `whereDoesntHave`, and
/// `whereRelation` on [ModelQuery].
final class RelationFilters {

  private RelationFilters() {}

  static <T> void has(
      ModelQuery<T> parent,
      Database db,
      String relationName,
      @Nullable UnaryOperator<ModelQuery<?>> constraint,
      String operator,
      long count) {
    if (count < 0) {
      throw new IllegalArgumentException("relationship count must not be negative, not " + count);
    }
    String op = checkCountOperator(operator);
    ModelMeta<T> parentMeta = parent.meta();
    Relation relation = parentMeta.relation(relationName);
    if (relation == null) {
      throw new IllegalArgumentException(
          parentMeta.type().getSimpleName() + " has no relationship '" + relationName + "'");
    }
    ModelMeta<?> relatedMeta = ModelMeta.of(relation.related());
    boolean selfTable = relatedMeta.table().equals(parentMeta.table());
    String relTableRef = selfTable ? relatedMeta.table() + "_rel" : relatedMeta.table();
    Query sub = selfTable
        ? Query.table(db, relatedMeta.table() + " as " + relTableRef)
        : Query.table(db, relatedMeta.table());
    if (relation.kind().isPivot()) {
      String pivot = Objects.requireNonNull(relation.table());
      sub.join(
          pivot,
          pivot + "." + Objects.requireNonNull(relation.relatedColumn()),
          "=",
          relTableRef + "." + relation.relatedKey());
      sub.whereColumn(
          pivot + "." + Objects.requireNonNull(relation.parentColumn()),
          "=",
          parentMeta.table() + "." + relation.localKey());
      if (relation.kind() == RelationKind.MORPH_TO_MANY) {
        sub.whereEq(
            pivot + "." + Objects.requireNonNull(relation.morphTypeColumn()),
            relation.morphTypeValue());
      }
    } else if (relation.kind().isThrough()) {
      String throughTable = Objects.requireNonNull(relation.table());
      boolean aliasThrough =
          throughTable.equals(parentMeta.table()) || throughTable.equals(relTableRef);
      String throughRef = aliasThrough ? throughTable + "_through" : throughTable;
      String joinTarget = aliasThrough ? throughTable + " as " + throughRef : throughTable;
      sub.join(
          joinTarget,
          throughRef + "." + Objects.requireNonNull(relation.relatedColumn()),
          "=",
          relTableRef + "." + relation.relatedKey());
      sub.whereColumn(
          throughRef + "." + Objects.requireNonNull(relation.parentColumn()),
          "=",
          parentMeta.table() + "." + relation.localKey());
      Class<?> throughClass = relation.through();
      if (throughClass != null) {
        String throughSoftDelete = ModelMeta.of(throughClass).softDeleteColumn();
        if (throughSoftDelete != null) {
          sub.whereNull(throughRef + "." + throughSoftDelete);
        }
      }
    } else {
      sub.whereColumn(
          relTableRef + "." + relation.relatedKey(),
          "=",
          parentMeta.table() + "." + relation.localKey());
      if (relation.kind().isMorph()) {
        sub.whereEq(
            relTableRef + "." + Objects.requireNonNull(relation.morphTypeColumn()),
            relation.morphTypeValue());
      }
    }

    ModelQuery<?> relatedQuery = new ModelQuery<>(relatedMeta, db, sub, relTableRef);
    if (constraint != null) {
      ModelQuery<?> returned = constraint.apply(relatedQuery);
      if (returned != relatedQuery) {
        throw new IllegalStateException(
            "whereHas('" + relationName + "'): the constraint must return the query it was given");
      }
    }
    relatedQuery.applyTrashedScopePublic();

    if (op.equals(">=") && count == 1L) {
      sub.selectRaw("1");
      parent.query().whereExists(sub);
    } else if ((op.equals("=") || op.equals("<=")) && count == 0L) {
      sub.selectRaw("1");
      parent.query().whereNotExists(sub);
    } else {
      sub.selectRaw("count(*)");
      Sql compiled = sub.toSql();
      java.util.List<@Nullable Object> src = compiled.args();
      @Nullable Object[] args = new Object[src.size() + 1];
      for (int i = 0; i < src.size(); i++) {
        args[i] = src.get(i);
      }
      args[src.size()] = count;
      parent.query().whereRaw("(" + compiled.sql() + ") " + op + " ?", args);
    }
  }

  private static String checkCountOperator(String op) {
    return switch (op) {
      case "=", "!=", "<>", "<", "<=", ">", ">=" -> op;
      default -> throw new IllegalArgumentException(
          "relationship count operator must be one of =, !=, <>, <, <=, >, >=, not '" + op + "'");
    };
  }
}
