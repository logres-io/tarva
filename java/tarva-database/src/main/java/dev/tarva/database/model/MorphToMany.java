package dev.tarva.database.model;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/// Polymorphic many-to-many models joined through a morph pivot table:
/// `@MorphToMany(name = "taggable") @Nullable List<Tag> tags` on `Post` reads
/// `taggables.taggable_type = 'post'`, `taggables.taggable_id = posts.id`, and
/// `taggables.tag_id = tags.id`.
@Documented
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.RECORD_COMPONENT)
public @interface MorphToMany {

  /// The morph column prefix (`"taggable"` → `taggable_type` and `taggable_id`).
  String name();

  /// The morph pivot table; empty means the plural of [#name()] (`"taggable"` → `"taggables"`).
  String table() default "";

  /// The morph type discriminator stored in `<name>_type`; empty means the snake_case record name
  /// of this model (e.g. `Post` → `"post"`).
  String type() default "";

  /// The pivot column holding the related model's key; empty means its snake_case record name plus
  /// `_id` (`"tag_id"`).
  String relatedColumn() default "";

  /// The column on this model matched against `<name>_id`; empty means its key column.
  String localKey() default "";

  /// The column on the related model matched against [#relatedColumn()]; empty means its key column.
  String relatedKey() default "";
}
