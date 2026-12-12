package io.belac.larajava.database.model;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/// Models joined to this one through a pivot table, as a `List`: `@BelongsToMany @Nullable
/// List<Tag> tags` on `Post` reads `post_tag.post_id` = `posts.id` and `post_tag.tag_id` =
/// `tags.id`.
@Documented
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.RECORD_COMPONENT)
public @interface BelongsToMany {

  /// The pivot table; empty means both snake_case record names in alphabetical order, joined
  /// by `_` (`post_tag`).
  String table() default "";

  /// The pivot column holding this model's key; empty means snake_case record name plus `_id`.
  String parentColumn() default "";

  /// The pivot column holding the related model's key; empty means its snake_case record name
  /// plus `_id`.
  String relatedColumn() default "";

  /// The column on this model that `parentColumn` holds; empty means its key column.
  String localKey() default "";

  /// The column on the related model that `relatedColumn` holds; empty means its key column.
  String relatedKey() default "";
}
