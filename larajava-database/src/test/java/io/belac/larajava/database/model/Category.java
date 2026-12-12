package io.belac.larajava.database.model;

import io.belac.larajava.ValueBased;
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
