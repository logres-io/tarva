package dev.seroni.database.model;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/// Marks a `String id` component on a `@Model` record as a client-assigned 26-character Crockford
/// Base32 ULID generated automatically via `Str.ulid(clock)` on `Models.create`.
@Target({ElementType.RECORD_COMPONENT, ElementType.FIELD})
@Retention(RetentionPolicy.RUNTIME)
public @interface UlidKey {}
