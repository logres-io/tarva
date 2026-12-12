package io.belac.larajava.validation;

import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// What the framework knows about an `@Input` record, written as plain source by
/// `larajava-processor` into `<Name>_` (`StorePost` → `StorePost_`, whose `META` field is the
/// instance): its fields and their types, and its binder.
///
/// It is also the [Converter] of the record as a nested input.
public interface InputMeta<T> extends Converter<T> {

  /// The metadata generated for `type`, found once per class. Throws [IllegalStateException]
  /// when there is none (the record is not an `@Input`, or the processor did not run).
  static <T> InputMeta<T> of(Class<T> type) {
    @SuppressWarnings("unchecked")
    InputMeta<T> meta = (InputMeta<T>) InputMetas.LOOKUP.get(type);
    return meta;
  }

  /// The input's record class.
  Class<T> type();

  /// Every field, in component order.
  List<InputField> fields();

  /// The field with this input name, or null.
  @Nullable InputField field(String name);

  /// Builds the record from the object `data`, whose keys start with `prefix` in messages
  /// (`""` at the top, `author.` below). Type errors and missing values go to `errors`; the
  /// record is always built, with placeholders where a value could not be read.
  T bind(InputData data, String prefix, ValidationErrors errors);

  /// [#bind(InputData, String, ValidationErrors)] at the top level.
  default T bind(InputData data, ValidationErrors errors) {
    return bind(data, "", errors);
  }

  /// Whether any field declares `@Transform` and needs pre-validation normalization.
  default boolean hasTransforms() {
    return false;
  }

  /// Applies declared `@Transform` normalizations to `data` before binding and rule checks.
  default InputData transform(InputData data) {
    return data;
  }

  /// Maps a validated `@Input(fills = Model.class)` record to its target model column values,
  /// skipping `@Fill(skip = true)` components and absent `Sometimes` fields.
  default Map<String, @Nullable Object> fillValues(T input) {
    throw new UnsupportedOperationException(
        type().getName() + " does not declare @Input(fills = ...)");
  }

  /// Binds a nested object; anything else is `The x field must be an array.`.
  @Override
  default @Nullable T convert(InputData value, String key, int index, ValidationErrors errors) {
    if (!value.isObject()) {
      return Convert.fail(Messages.ARRAY, key, index, errors);
    }
    InputData prepared = hasTransforms() ? transform(value) : value;
    return bind(prepared, Bind.key(key, index) + ".", errors);
  }
}
