package io.belac.larajava.validation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/// Customizes how a component of an `@Input(fills = Model.class)` record maps to its target model.
@Documented
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.RECORD_COMPONENT)
public @interface Fill {

  /// Target column name on the model (defaults to the component's snake_case name).
  String column() default "";

  /// Excludes this component from generated fill values (for extra inputs like `tagIds`).
  boolean skip() default false;
}
