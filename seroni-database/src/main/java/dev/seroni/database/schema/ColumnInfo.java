package dev.seroni.database.schema;

import dev.seroni.ValueBased;

/// A column as the database reports it. `type` is the database's own name for the type
/// (`varchar(255)` on SQLite, `character varying` on PostgreSQL).
@ValueBased
public record ColumnInfo(String name, String type, boolean nullable) {}
