package io.belac.larajava.validation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/// Marks a record as request input. `larajava-processor` writes `<Name>_` beside it: a field-name
/// constant per component (`StorePost_.TITLE`) and the binder, as plain source.
///
/// The input passed to [Validate#input] also implements [FormRequest]. A record used only as a
/// nested input (a component of another input, or the item of a `List`) may be a plain
/// `@Input` record: its own rules are never consulted; the parent's rules address its fields by
/// dotted name or through [Rule#each(FieldRules...)].
@Documented
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.TYPE)
public @interface Input {

  /// Optional `@Model` class this input fills (matching Laravel Rust's `#[laravel::input(fills =
  /// Post)]`). When set, `larajava-processor` checks every non-skipped field against the model's
  /// columns at compile time and generates `fillValues(input)` for `Models.create` / `Models.update`.
  Class<?> fills() default void.class;
}
