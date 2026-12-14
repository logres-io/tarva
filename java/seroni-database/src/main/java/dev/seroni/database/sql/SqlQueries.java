package dev.seroni.database.sql;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/// Marks a top-level interface whose methods declare compile-time-verified typed SQL queries.
///
/// `seroni-processor` generates `<Name>_` beside the interface implementing every `@Sql` /
/// `@SqlFile` method with zero runtime reflection, validated `:param` bindings, and positional
/// record row mappers:
///
/// ```java
/// @SqlQueries
/// public interface PostQueries {
///   @Sql("SELECT p.id, p.title, u.name AS author_name FROM posts p JOIN users u ON u.id = p.user_id WHERE p.user_id = :authorId")
///   List<PostSummary> byAuthor(long authorId);
/// }
///
/// List<PostSummary> posts = PostQueries_.current().byAuthor(42L);
/// ```
@Documented
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.TYPE)
public @interface SqlQueries {

  /// Optional resource path to a SQL schema dump (e.g. `"schema.sql"` from `schema:dump`) used
  /// by `seroni-processor` to verify referenced table names at compile time.
  String schema() default "";
}
