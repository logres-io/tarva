package dev.seroni.processor;

import java.util.ArrayList;
import java.util.List;
import javax.lang.model.element.TypeElement;

/// A checked model record: everything [MetaWriter] needs to write its `<Name>_` class.
final class ModelSpec {

  final TypeElement type;
  final String packageName;
  final String simpleName;
  final String table;
  final String keyColumn;
  /// `LONG` or `UUID`, the name of the runtime `KeyType` constant.
  final String keyType;
  /// The soft-delete column name if `@SoftDeletes` is present, else null.
  final String softDeleteColumn;
  /// The optimistic-locking version column name if `@Version` is present, else null.
  final String versionColumn;
  /// Every component, in declaration order.
  final List<ComponentSpec> components;

  ModelSpec(
      TypeElement type,
      String packageName,
      String table,
      String keyColumn,
      String keyType,
      String softDeleteColumn,
      String versionColumn,
      List<ComponentSpec> components) {
    this.type = type;
    this.packageName = packageName;
    this.simpleName = type.getSimpleName().toString();
    this.table = table;
    this.keyColumn = keyColumn;
    this.keyType = keyType;
    this.softDeleteColumn = softDeleteColumn;
    this.versionColumn = versionColumn;
    this.components = List.copyOf(components);
  }

  List<ColumnSpec> columns() {
    List<ColumnSpec> out = new ArrayList<>();
    for (ComponentSpec c : components) {
      if (c instanceof ColumnSpec column) {
        out.add(column);
      }
    }
    return out;
  }

  List<RelationSpec> relations() {
    List<RelationSpec> out = new ArrayList<>();
    for (ComponentSpec c : components) {
      if (c instanceof RelationSpec relation) {
        out.add(relation);
      }
    }
    return out;
  }

  List<CountSpec> counts() {
    List<CountSpec> out = new ArrayList<>();
    for (ComponentSpec c : components) {
      if (c instanceof CountSpec count) {
        out.add(count);
      }
    }
    return out;
  }

  List<AggregateSpec> aggregates() {
    List<AggregateSpec> out = new ArrayList<>();
    for (ComponentSpec c : components) {
      if (c instanceof AggregateSpec agg) {
        out.add(agg);
      }
    }
    return out;
  }

  /// The column of the component `name`, or null.
  ColumnSpec column(String name) {
    for (ColumnSpec c : columns()) {
      if (c.name.equals(name)) {
        return c;
      }
    }
    return null;
  }

  /// The column with SQL name `sqlColumn`, or null.
  ColumnSpec columnBySqlName(String sqlColumn) {
    for (ColumnSpec c : columns()) {
      if (c.column.equals(sqlColumn)) {
        return c;
      }
    }
    return null;
  }
}
