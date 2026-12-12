package app.models;

import io.belac.larajava.database.model.BelongsTo;
import io.belac.larajava.database.model.Model;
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
