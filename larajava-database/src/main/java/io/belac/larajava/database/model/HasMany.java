package io.belac.larajava.database.model;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/// The models whose foreign key points at this one, as a `List`: `@HasMany @Nullable
/// List<Post> posts` on `User` reads `posts.user_id` = `users.id`.
@Documented
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.RECORD_COMPONENT)
public @interface HasMany {

  /// The column on the related model; empty means the snake_case of this record's name plus
  /// `_id`.
  String foreignKey() default "";

  /// The column on this model; empty means its key column.
  String localKey() default "";
}
