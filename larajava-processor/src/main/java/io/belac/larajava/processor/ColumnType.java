package io.belac.larajava.processor;

/// The Java types a model column may have, with the `Row` getters that read them by index.
enum ColumnType {
  LONG("long", "java.lang.Long", "longValue", "longOrNull"),
  INT("int", "java.lang.Integer", "intValue", "intOrNull"),
  BOOLEAN("boolean", "java.lang.Boolean", "bool", "boolOrNull"),
  DOUBLE("double", "java.lang.Double", "doubleValue", "doubleOrNull"),
  STRING(null, "java.lang.String", "string", "stringOrNull"),
  DECIMAL(null, "java.math.BigDecimal", "decimal", "decimalOrNull"),
  INSTANT(null, "java.time.Instant", "instant", "instantOrNull"),
  LOCAL_DATE(null, "java.time.LocalDate", "localDate", "localDateOrNull"),
  LOCAL_DATE_TIME(null, "java.time.LocalDateTime", "localDateTime", "localDateTimeOrNull"),
  UUID(null, "java.util.UUID", "uuid", "uuidOrNull"),
  BYTES(null, null, "bytes", "bytesOrNull"),
  /// Stored by `name()`; the enum's own type is on the [ColumnSpec] and is passed to the
  /// getter.
  ENUM(null, null, "enumValue", "enumOrNull"),
  /// `Encrypted<String>`, stored as an encrypted text payload.
  ENCRYPTED_STRING(null, null, null, null),
  /// `Encrypted<T>` (non-String JSON value), stored as an encrypted JSON text payload.
  ENCRYPTED_JSON(null, null, null, null),
  /// `PasswordHash`, stored as a bcrypt hash string and omitted from JSON.
  PASSWORD_HASH(null, Names.PASSWORD_HASH, null, null),
  /// `@JsonColumn` on a concrete type `T`, stored as JSON text.
  JSON(null, null, null, null),
  /// `@JsonColumn` on `List<E>`, stored as a JSON array string.
  JSON_LIST(null, null, null, null),
  /// `@JsonColumn` on `Map<String, V>`, stored as a JSON object string.
  JSON_MAP(null, null, null, null);

  /// The primitive this type also accepts (`long` for `LONG`), or null.
  final String primitive;
  /// The reference type, or null for `byte[]` and enums.
  final String boxed;
  /// The `Row` getter for a non-null column.
  final String getter;
  /// The `Row` getter for a nullable column.
  final String nullableGetter;

  ColumnType(String primitive, String boxed, String getter, String nullableGetter) {
    this.primitive = primitive;
    this.boxed = boxed;
    this.getter = getter;
    this.nullableGetter = nullableGetter;
  }
}
