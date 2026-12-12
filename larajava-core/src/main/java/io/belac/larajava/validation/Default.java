package io.belac.larajava.validation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/// Default fallback value for a lenient [@QueryInput] component when missing, blank or invalid
/// (matching Laravel Rust's `#[default = ...]` on `#[laravel::query]`).
@Documented
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.RECORD_COMPONENT)
public @interface Default {

  /// The fallback value as text (for example `"1"`, `"false"`, `""`, `"LOW"`).
  String value() default "";
}
