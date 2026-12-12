package io.belac.larajava.validation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/// The input name of a component of an [Input] record, when it is not the snake_case of the
/// component's name: `@Field("e-mail") String email`.
@Documented
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.RECORD_COMPONENT)
public @interface Field {

  /// The name in the request body or query string.
  String value();
}
