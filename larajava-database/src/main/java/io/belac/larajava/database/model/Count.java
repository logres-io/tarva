package io.belac.larajava.database.model;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/// A `@Nullable Integer` component that `withCount` fills with the number of related rows:
/// `@Count("comments") @Nullable Integer commentsCount`. It stays `null` until counted.
@Documented
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.RECORD_COMPONENT)
public @interface Count {

  /// The name of the relationship component to count.
  String value();
}
