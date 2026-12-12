package io.belac.larajava.database.model;

import io.belac.larajava.ValueBased;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// A blog post: an enum column, a database default, nullable columns, all relationship kinds
/// but has-one, and a count.
@ValueBased
@Model
public record Post(
    long id,
    long userId,
    String title,
    @Nullable String body,
    PostStatus status,
    @DbDefault long votes,
    @Nullable Double rating,
    @Nullable Instant publishedAt,
    Instant createdAt,
    Instant updatedAt,
    @BelongsTo @Nullable User user,
    @HasMany @Nullable List<Comment> comments,
    @BelongsToMany @Nullable List<Tag> tags,
    @Count("comments") @Nullable Integer commentsCount) {}
