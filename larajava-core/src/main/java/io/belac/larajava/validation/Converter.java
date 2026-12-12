package io.belac.larajava.validation;

import org.jspecify.annotations.Nullable;

/// Turns one present, non-null input value into a component's type. The generated binders use
/// the ones in [Convert] and every `<Name>_.META` (which converts a nested object).
@FunctionalInterface
public interface Converter<T> {

  /// The converted value, or null after reporting a type error under the field's key: `key`
  /// itself, or `key.index` for a list item (`index` is -1 when the value is not one).
  @Nullable T convert(InputData value, String key, int index, ValidationErrors errors);
}
