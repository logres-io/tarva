package dev.seroni.database.model;

import dev.seroni.ValueBased;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// A category tree: relationships from a model to itself.
@ValueBased
@Model
public record Category(
    long id,
    @Nullable Long parentId,
    String name,
    @BelongsTo @Nullable Category parent,
    @HasMany(foreignKey = "parent_id") @Nullable List<Category> children) {}
