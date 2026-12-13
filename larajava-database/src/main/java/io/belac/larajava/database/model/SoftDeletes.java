package io.belac.larajava.database.model;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/// Marks a `@Model` record as soft-deletable: deleting stamps the soft-delete timestamp column
/// instead of removing the row, and queries exclude soft-deleted rows unless `withTrashed()` or
/// `onlyTrashed()` is requested.
///
/// The record must declare a `@Nullable Instant` column matching [#column()] (default
/// `deleted_at`, e.g. `@Nullable Instant deletedAt`).
@Documented
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.TYPE)
public @interface SoftDeletes {

  /// The timestamp column holding the deletion instant; defaults to `deleted_at`.
  String column() default "deleted_at";
}
