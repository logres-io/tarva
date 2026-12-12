package io.belac.larajava.validation;

import io.belac.larajava.ValueBased;
import org.jspecify.annotations.Nullable;

/// One field of an `@Input` record as the rules see it. The generated `<Name>_` lists them.
///
/// @param name the input name (`published_at`)
/// @param type what the field holds
/// @param elementType for a list, what each item holds; otherwise null
/// @param input the `@Input` record of a nested field or of a list's items; otherwise null
/// @param nullable whether the component is `@Nullable` (or `Sometimes<@Nullable T>`)
/// @param sometimes whether the component is a [Sometimes], whose rules are skipped when absent
@ValueBased
public record InputField(
    String name,
    FieldType type,
    @Nullable FieldType elementType,
    @Nullable Class<?> input,
    boolean nullable,
    boolean sometimes) {

  /// A scalar field.
  public static InputField of(String name, FieldType type) {
    return new InputField(name, type, null, null, false, false);
  }

  /// A nested input.
  public static InputField of(String name, Class<? extends Record> input) {
    return new InputField(name, FieldType.INPUT, null, input, false, false);
  }

  /// A list of scalars.
  public static InputField listOf(String name, FieldType elementType) {
    return new InputField(name, FieldType.LIST, elementType, null, false, false);
  }

  /// A list of nested inputs.
  public static InputField listOf(String name, Class<? extends Record> input) {
    return new InputField(name, FieldType.LIST, FieldType.INPUT, input, false, false);
  }

  /// This field, nullable.
  public InputField asNullable() {
    return new InputField(name, type, elementType, input, true, sometimes);
  }

  /// This field, wrapped in [Sometimes].
  public InputField asSometimes() {
    return new InputField(name, type, elementType, input, nullable, true);
  }
}
