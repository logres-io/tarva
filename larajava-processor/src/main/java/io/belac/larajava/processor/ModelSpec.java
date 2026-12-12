package io.belac.larajava.processor;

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
  /// Every component, in declaration order.
  final List<ComponentSpec> components;

  ModelSpec(
      TypeElement type,
      String packageName,
      String table,
      String keyColumn,
      String keyType,
      List<ComponentSpec> components) {
    this.type = type;
    this.packageName = packageName;
    this.simpleName = type.getSimpleName().toString();
    this.table = table;
    this.keyColumn = keyColumn;
    this.keyType = keyType;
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

  /// The column of the component `name`, or null.
  ColumnSpec column(String name) {
    for (ColumnSpec c : columns()) {
      if (c.name.equals(name)) {
        return c;
      }
    }
    return null;
  }
}
