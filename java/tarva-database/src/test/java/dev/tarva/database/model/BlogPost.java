package dev.tarva.database.model;

import dev.tarva.ValueBased;
import org.jspecify.annotations.Nullable;

/// A post by an [Author], for the JSON tests (it has no table).
@ValueBased
@Model
public record BlogPost(long id, long authorId, String title, @BelongsTo @Nullable Author author) {}
