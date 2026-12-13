package io.belac.larajava.processor;

import javax.lang.model.element.TypeElement;

/// A column component.
final class ColumnSpec implements ComponentSpec {

  final String name;
  /// The column name (`user_id`).
  final String column;
  /// The generated constant's name (`USER_ID`).
  final String constant;
  final ColumnType type;
  /// Whether the component is a primitive (`long` rather than `Long`).
  final boolean primitive;
  final boolean nullable;
  final boolean dbDefault;
  /// The enum's type for [ColumnType#ENUM], else null.
  final TypeElement enumType;
  /// The payload type `T` for [ColumnType#ENCRYPTED_JSON] (`Encrypted<T>`), or the target/element/value
  /// type for [ColumnType#JSON], [ColumnType#JSON_LIST], [ColumnType#JSON_MAP], else null.
  final TypeElement encryptedType;

  ColumnSpec(
      String name,
      String column,
      ColumnType type,
      boolean primitive,
      boolean nullable,
      boolean dbDefault,
      TypeElement enumType,
      TypeElement encryptedType) {
    this.name = name;
    this.column = column;
    this.constant = MetaWriter.constantName(column);
    this.type = type;
    this.primitive = primitive;
    this.nullable = nullable;
    this.dbDefault = dbDefault;
    this.enumType = enumType;
    this.encryptedType = encryptedType;
  }

  boolean isEncrypted() {
    return type == ColumnType.ENCRYPTED_STRING || type == ColumnType.ENCRYPTED_JSON;
  }

  boolean isJson() {
    return type == ColumnType.JSON || type == ColumnType.JSON_LIST || type == ColumnType.JSON_MAP;
  }

  boolean isSecret() {
    return isEncrypted() || type == ColumnType.PASSWORD_HASH;
  }

  boolean hasCustomWrite() {
    return isSecret() || isJson();
  }

  @Override
  public String name() {
    return name;
  }
}
