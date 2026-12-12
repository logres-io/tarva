package io.belac.larajava.validation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/// Normalizes a string input field as soon as it binds, before validation rules and database
/// checks (`unique`/`exists`) see it.
@Documented
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.RECORD_COMPONENT)
public @interface Transform {

  TransformKind[] value();
}
