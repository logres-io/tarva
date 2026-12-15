package app.models;

import dev.tarva.database.model.BelongsTo;
import dev.tarva.database.model.Count;
import dev.tarva.database.model.HasMany;
import dev.tarva.database.model.Model;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// A post by a [User]. It is public once `publishedAt` is set.
@Model
public record Post(
    long id,
    long userId,
    String title,
    String body,
    @Nullable Instant publishedAt,
    @Nullable Instant lastCommentedAt,
    Instant createdAt,
    Instant updatedAt,
    @BelongsTo @Nullable User user,
    @HasMany @Nullable List<Comment> comments,
    @Count("comments") @Nullable Integer commentsCount) {}
