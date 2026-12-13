package io.belac.larajava.database.model;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/// Marks a `@Nullable` numeric component (`Double` or `BigDecimal`) populated by
/// `ModelQuery.withAvg(relation, column)`.
@Documented
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.RECORD_COMPONENT)
public @interface Avg {

  String relation();

  String column();
}
