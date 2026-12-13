package io.belac.larajava.database.model;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/// Marks a `@Model` component as a JSON-serialized column stored as text/JSON in the database and
/// transparently converted via [io.belac.larajava.json.Json] on read and write.
@Documented
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.RECORD_COMPONENT)
public @interface JsonColumn {}
