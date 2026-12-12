package io.belac.larajava.validation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/// Marks a record as a lenient query-string filter (matching Laravel Rust's `#[laravel::query]`).
///
/// Components that are `@Nullable` or carry `@Default` silently fall back to `null` or their
/// default value when a query parameter is missing, blank, malformed, or an unknown enum constant.
/// Required components without `@Nullable` or `@Default` answer `400 Bad Request` when invalid.
@Documented
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.TYPE)
public @interface QueryInput {}
