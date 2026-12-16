package dev.tarva.database.model;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/// A single related model reached through an intermediate `@Model`:
/// `@HasOneThrough(through = Post.class) @Nullable Comment featuredComment` on `User` joins
/// `posts.user_id = users.id` and `comments.post_id = posts.id`.
@Documented
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.RECORD_COMPONENT)
public @interface HasOneThrough {

  /// The intermediate `@Model` record class.
  Class<?> through();

  /// The foreign key on the intermediate model pointing at this model; empty means this model's
  /// snake_case record name plus `_id`.
  String firstKey() default "";

  /// The foreign key on the target model pointing at the intermediate model; empty means the
  /// intermediate model's snake_case record name plus `_id`.
  String secondKey() default "";

  /// The local key on this model; empty means its key column.
  String localKey() default "";

  /// The local key on the intermediate model; empty means its key column.
  String secondLocalKey() default "";
}
