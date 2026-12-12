package io.belac.larajava.database.model;

import io.belac.larajava.ValueBased;
import org.jspecify.annotations.Nullable;

/// A post by an [Author], for the JSON tests (it has no table).
@ValueBased
@Model
public record BlogPost(long id, long authorId, String title, @BelongsTo @Nullable Author author) {}
