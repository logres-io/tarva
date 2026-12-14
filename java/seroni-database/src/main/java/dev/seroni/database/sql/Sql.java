package dev.seroni.database.sql;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/// Declares an inline typed SQL statement on a method of a [SqlQueries] interface.
///
/// Named parameters (`:paramName`) are verified against the method's parameter names at compile
/// time and rewritten to `?` placeholders. `Collection` parameters are automatically expanded for
/// `IN (:ids)` clauses.
@Documented
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.METHOD)
public @interface Sql {

  /// The SQL statement with named `:param` placeholders.
  String value();
}
