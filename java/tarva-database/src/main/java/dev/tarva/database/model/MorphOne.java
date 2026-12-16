package dev.tarva.database.model;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/// A single polymorphic child model: `@MorphOne(name = "imageable") @Nullable Image avatar` on
/// `User` reads `images.imageable_type = 'user'` and `images.imageable_id = users.id`.
@Documented
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.RECORD_COMPONENT)
public @interface MorphOne {

  /// The morph column prefix (`"imageable"` → `imageable_type` and `imageable_id`).
  String name();

  /// The morph type discriminator stored in `<name>_type`; empty means the snake_case record name
  /// of this model (e.g. `BlogPost` → `"blog_post"`).
  String type() default "";

  /// The column on this model matched against `<name>_id`; empty means its key column.
  String localKey() default "";
}
