package app.models;

import dev.seroni.database.model.BelongsTo;
import dev.seroni.database.model.Model;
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
