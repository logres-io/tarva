package dev.tarva.database.model;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/// Polymorphic child models as a `List`: `@MorphMany(name = "commentable") @Nullable List<Comment>
/// comments` on `Post` reads `comments.commentable_type = 'post'` and
/// `comments.commentable_id = posts.id`.
@Documented
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.RECORD_COMPONENT)
public @interface MorphMany {

  /// The morph column prefix (`"commentable"` → `commentable_type` and `commentable_id`).
  String name();

  /// The morph type discriminator stored in `<name>_type`; empty means the snake_case record name
  /// of this model (e.g. `BlogPost` → `"blog_post"`).
  String type() default "";

  /// The column on this model matched against `<name>_id`; empty means its key column.
  String localKey() default "";
}
