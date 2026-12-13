package dev.seroni.database.model;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/// Marks a `long` or `int` column on a `@Model` record as its optimistic-locking version column.
///
/// New rows start at version `1` automatically. Every `Models.update`, `Models.save`,
/// `Models.increment`, `Models.decrement`, and `Models.delete` adds `AND <version> = ?` and
/// increments the version atomically; if another writer modified the row first, Seroni throws
/// [dev.seroni.database.OptimisticLockException] (HTTP `409 Conflict`).
@Documented
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.RECORD_COMPONENT)
public @interface Version {}
