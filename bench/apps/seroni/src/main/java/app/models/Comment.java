package app.models;

import dev.seroni.database.model.Model;
import java.time.Instant;

/// A comment by a [User] on a [Post].
@Model
public record Comment(
    long id, long postId, long userId, String body, Instant createdAt, Instant updatedAt) {}
