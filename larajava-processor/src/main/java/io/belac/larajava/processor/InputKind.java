package io.belac.larajava.processor;

/// The value types an input field may hold, with the runtime pieces the binder writes for them.
enum InputKind {
  STRING("java.lang.String", null, "STRING", "STRING"),
  LONG("java.lang.Long", "long", "LONG", "INTEGER"),
  INT("java.lang.Integer", "int", "INTEGER", "INTEGER"),
  DOUBLE("java.lang.Double", "double", "DOUBLE", "NUMBER"),
  BOOLEAN("java.lang.Boolean", "boolean", "BOOLEAN", "BOOLEAN"),
  DECIMAL("java.math.BigDecimal", null, "DECIMAL", "NUMBER"),
  INSTANT("java.time.Instant", null, "INSTANT", "DATE"),
  LOCAL_DATE("java.time.LocalDate", null, "LOCAL_DATE", "DATE"),
  UUID("java.util.UUID", null, "UUID", "UUID"),
  /// By name; the enum's own type is on the [InputFieldSpec].
  ENUM(null, null, null, "ENUM"),
  /// A nested `@Input` record, bound by its own `<Name>_.META`.
  INPUT(null, null, null, "INPUT");

  /// The reference type, or null for enums and inputs.
  final String boxed;
  /// The primitive this type also accepts (`long` for `LONG`), or null.
  final String primitive;
  /// The `Convert` constant that reads it, or null for enums and inputs.
  final String converter;
  /// The runtime `FieldType` constant.
  final String fieldType;

  InputKind(String boxed, String primitive, String converter, String fieldType) {
    this.boxed = boxed;
    this.primitive = primitive;
    this.converter = converter;
    this.fieldType = fieldType;
  }
}
