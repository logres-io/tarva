package app.models;

import dev.tarva.database.model.BelongsTo;
import dev.tarva.database.model.Model;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/// A comment by a [User] on a [Post].
@Model
public record Comment(
    long id,
    long postId,
    long userId,
    String body,
    Instant createdAt,
    Instant updatedAt,
    @BelongsTo @Nullable User user) {}
