package dev.seroni.database.sql;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/// Loads a typed SQL statement at compile time from a resource file (for example
/// `"sql/posts_by_author.sql"` under `src/main/resources` or `src/test/resources`).
@Documented
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.METHOD)
public @interface SqlFile {

  /// Resource path to the `.sql` file.
  String value();
}
