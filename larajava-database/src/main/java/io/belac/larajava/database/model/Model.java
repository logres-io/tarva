package io.belac.larajava.database.model;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/// Marks a record as a model: `larajava-processor` writes `<Name>_`, its [ModelMeta].
///
/// ```java
/// @Model
/// public record Post(long id, String title, Instant createdAt, Instant updatedAt) {}
/// ```
///
/// Every component that is not a relationship or a [Count] is a column, named the snake_case
/// of the component (or by [io.belac.larajava.database.Column]). The component `id` (`long` or
/// `UUID`) is the primary key.
@Documented
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.TYPE)
public @interface Model {

  /// The table; empty means the snake_case plural of the record name (`BlogPost` →
  /// `blog_posts`).
  String table() default "";
}
