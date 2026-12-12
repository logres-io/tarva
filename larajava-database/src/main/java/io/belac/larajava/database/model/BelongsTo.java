package io.belac.larajava.database.model;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/// The model this one points at through a foreign key on this model's table:
/// `@BelongsTo @Nullable User user` reads `posts.user_id` → `users.id`.
@Documented
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.RECORD_COMPONENT)
public @interface BelongsTo {

  /// The column on this model; empty means the snake_case component name plus `_id`.
  String foreignKey() default "";

  /// The column on the related model; empty means its key column.
  String ownerKey() default "";
}
