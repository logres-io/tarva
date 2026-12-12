package io.belac.larajava.database.model;

import io.belac.larajava.ValueBased;
import io.belac.larajava.database.Column;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/// A comment on a [Post]: a renamed column, no `updatedAt`, and a belongs-to with its foreign
/// key given.
@ValueBased
@Model
public record Comment(
    long id,
    long postId,
    long authorId,
    @Column("content") String body,
    Instant createdAt,
    @BelongsTo @Nullable Post post,
    @BelongsTo(foreignKey = "author_id") @Nullable User writer) {}
